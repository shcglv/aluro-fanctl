package com.aluro.fanctl;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;

/**
 * Robust Binder bridge to the FYT {@code com.syu.ms} service.
 *
 * <p>Protocol used (verified against the existing FYT applications):</p>
 * <pre>
 * bind: Intent("com.syu.ms.toolkit").setPackage("com.syu.ms")
 *       fallback: Intent().setPackage("com.syu.ms")
 * toolkit.transact(1): token "com.syu.ipc.IRemoteToolkit", int moduleId
 *                       -> IBinder module
 * module.transact(1):  token "com.syu.ipc.IRemoteModule", int cmdId,
 *                       int[]{0|1}, float[0], String[0], FLAG_ONEWAY
 * module.transact(3):  register IModuleCallback for 0x3f7
 * </pre>
 *
 * <p>Connection loss clears {@code bound}/{@code connected}, unlinks Binder
 * death recipients and retries with a 2 s → 5 s → 15 s → 30 s backoff.
 * Registration of the feedback callback is best-effort: a firmware that
 * rejects it must never crash the app. Without a real 0x3f7 callback the
 * reported state stays {@code SENT_ON}/{@code SENT_OFF}; only an actual
 * callback produces {@code CONFIRMED_ON}/{@code CONFIRMED_OFF}.</p>
 *
 * <p>All calls may be made from any thread. Connection work and the periodic
 * re-assert run on the supplied {@link Handler} (the service passes its
 * background worker handler).</p>
 */
public final class MsIpc {

    private static final String TAG = "AluroFanIpc";

    public static final String MS_PACKAGE = "com.syu.ms";
    public static final String ACTION_TOOLKIT = "com.syu.ms.toolkit";
    public static final String TOKEN_TOOLKIT = "com.syu.ipc.IRemoteToolkit";
    public static final String TOKEN_MODULE = "com.syu.ipc.IRemoteModule";
    public static final String TOKEN_CALLBACK = "com.syu.ipc.IModuleCallback";

    public static final int DEFAULT_MODULE_ID = 4;
    public static final int DEFAULT_CMD_ID = 7;
    public static final int CALLBACK_CODE_FAN = 0x3f7; // 1015

    private static final int TRANSACT_GET_MODULE = 1;
    private static final int TRANSACT_COMMAND = 1;
    private static final int TRANSACT_REGISTER_CALLBACK = 3;
    private static final int FLAG_ONEWAY = 1;

    private static final long DEFAULT_REASSERT_INTERVAL_MS = 60L * 1000L;
    private static final long[] RECONNECT_DELAYS_MS = {
            2L * 1000L, 5L * 1000L, 15L * 1000L, 30L * 1000L
    };

    /** Honest feedback state. */
    public enum FeedbackStatus {
        UNKNOWN,
        SENT_ON,
        SENT_OFF,
        CONFIRMED_ON,
        CONFIRMED_OFF;

        public boolean isConfirmed() {
            return this == CONFIRMED_ON || this == CONFIRMED_OFF;
        }

        public boolean isOn() {
            return this == CONFIRMED_ON || this == SENT_ON;
        }
    }

    /** Listener called on the supplied handler thread. */
    public interface Listener {
        void onConnectionChanged(boolean connected);

        void onFeedbackChanged(FeedbackStatus status);
    }

    private final Context context;
    private final Handler handler;
    private final Object lock = new Object();

    private volatile boolean active;
    private volatile boolean bound;
    private boolean bindRequested;
    /**
     * Cached connection state for the UI/main thread. It is updated by the
     * worker/death-recipient paths and must never require a Binder transact to
     * read.
     */
    private volatile boolean connected;
    private boolean usingFallback;
    /** Cached so a notification build never calls into Binder. */
    private volatile boolean callbackRegistered;
    /** True once a real 0x3f7 registration attempt was made on this link. */
    private volatile boolean callbackRegistrationAttempted;
    private int connectAttempt;
    private int moduleId = DEFAULT_MODULE_ID;
    private int cmdId = DEFAULT_CMD_ID;

    private IBinder toolkit;
    private IBinder module;
    private ServiceConnection activeConnection;
    /** Cached feedback status; safe to read from any thread. */
    private volatile FeedbackStatus feedbackStatus = FeedbackStatus.UNKNOWN;
    private Listener listener;
    private volatile boolean desiredFanOn = true;
    private volatile boolean hasDesiredState = true;
    private volatile boolean reassertEnabled = true;
    private long reassertIntervalMs = DEFAULT_REASSERT_INTERVAL_MS;
    private volatile String lastError = "";

    private final IBinder.DeathRecipient toolkitDeathRecipient =
            new IBinder.DeathRecipient() {
                @Override
                public void binderDied() {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleConnectionLost();
                        }
                    });
                }
            };

    private final IBinder.DeathRecipient moduleDeathRecipient =
            new IBinder.DeathRecipient() {
                @Override
                public void binderDied() {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleConnectionLost();
                        }
                    });
                }
            };

    private final Runnable reconnectRunnable = new Runnable() {
        @Override
        public void run() {
            boolean ready;
            boolean fallback;
            synchronized (lock) {
                ready = active && !bound && !bindRequested
                        && activeConnection == null;
                fallback = usingFallback;
            }
            if (ready) {
                bindInternal(fallback);
            }
        }
    };

    private final Runnable reassertRunnable = new Runnable() {
        @Override
        public void run() {
            boolean enabled;
            boolean connectedNow;
            boolean desired;
            boolean hasDesired;
            long interval;
            synchronized (lock) {
                enabled = active && reassertEnabled;
                connectedNow = isBinderAliveLocked();
                desired = desiredFanOn;
                hasDesired = hasDesiredState;
                interval = reassertIntervalMs;
            }
            if (!enabled) {
                return;
            }
            if (connectedNow && hasDesired) {
                sendFan(desired, true);
            }
            synchronized (lock) {
                enabled = active && reassertEnabled;
            }
            if (enabled) {
                handler.postDelayed(this, interval);
            }
        }
    };

    /**
     * The callback object is intentionally a plain {@link Binder}: the remote
     * service writes one-way callbacks into it and must never be able to crash
     * the app with an unexpected transact code.
     */
    private final Binder callback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == 1) {
                try {
                    data.enforceInterface(TOKEN_CALLBACK);
                    int callbackCode = data.readInt();
                    int[] ints = data.createIntArray();
                    float[] floats = data.createFloatArray();
                    String[] strings = data.createStringArray();
                    if (callbackCode == CALLBACK_CODE_FAN) {
                        handleFeedback(ints, floats);
                    }
                    if (reply != null) {
                        reply.writeNoException();
                    }
                    return true;
                } catch (Throwable ignored) {
                    return false;
                }
            }
            try {
                return super.onTransact(code, data, reply, flags);
            } catch (Throwable ignored) {
                return false;
            }
        }
    };

    public MsIpc(Context context) {
        this(context, new Handler(Looper.getMainLooper()));
    }

    public MsIpc(Context context, Handler handler) {
        if (context == null) {
            throw new IllegalArgumentException("context must not be null");
        }
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        this.context = context.getApplicationContext();
        this.handler = handler;
    }

    // ------------------------------------------------------------------
    // Configuration
    // ------------------------------------------------------------------

    public int getModuleId() {
        synchronized (lock) {
            return moduleId;
        }
    }

    /**
     * Changes the FYT module id. A live connection is re-established so the
     * new module can be resolved.
     */
    public void setModuleId(int moduleId) {
        if (moduleId < 0) {
            throw new IllegalArgumentException("moduleId must not be negative");
        }
        boolean changed;
        synchronized (lock) {
            changed = this.moduleId != moduleId;
            this.moduleId = moduleId;
        }
        if (changed) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isActive()) {
                        releaseBinding(true);
                        synchronized (lock) {
                            usingFallback = false;
                        }
                        bindInternal(false);
                    }
                }
            });
        }
    }

    public int getCmdId() {
        synchronized (lock) {
            return cmdId;
        }
    }

    public void setCmdId(int cmdId) {
        if (cmdId < 0) {
            throw new IllegalArgumentException("cmdId must not be negative");
        }
        synchronized (lock) {
            this.cmdId = cmdId;
        }
    }

    public void configure(int moduleId, int cmdId) {
        setCmdId(cmdId);
        setModuleId(moduleId);
    }

    public void setListener(Listener listener) {
        synchronized (lock) {
            this.listener = listener;
        }
    }

    public static long[] reconnectDelaysMs() {
        return RECONNECT_DELAYS_MS.clone();
    }

    // ------------------------------------------------------------------
    // Bind lifecycle
    // ------------------------------------------------------------------

    /** Starts binding and the periodic re-assert loop. */
    public void bind() {
        boolean alreadyBound;
        synchronized (lock) {
            if (!active) {
                active = true;
                connectAttempt = 0;
            }
            alreadyBound = bindRequested || activeConnection != null;
        }
        handler.post(new Runnable() {
            @Override
            public void run() {
                synchronized (lock) {
                    if (!active) {
                        return;
                    }
                }
                startReassertLoop();
                if (!alreadyBound) {
                    bindInternal(false);
                }
            }
        });
    }

    /**
     * Releases the Binder, cancels callbacks and resets the connection status.
     * The feedback callback object is dropped locally and a best-effort remote
     * unregister is attempted. Call this on the MsIpc handler/worker thread:
     * unregistering performs Binder I/O.
     */
    public void unbind() {
        synchronized (lock) {
            active = false;
            connectAttempt = 0;
        }
        handler.removeCallbacks(reconnectRunnable);
        handler.removeCallbacks(reassertRunnable);
        releaseBinding(true);
    }

    public boolean isBound() {
        synchronized (lock) {
            return bound;
        }
    }

    /**
     * Cached connection flag. Safe for the UI/main thread: it never touches a
     * Binder and never waits on a transact. Binder liveness is still checked
     * before an actual command/re-assert on the worker.
     */
    public boolean isConnected() {
        return connected;
    }

    /** Worker-only liveness check used before a Binder transaction. */
    private boolean isBinderAliveLocked() {
        IBinder moduleBinder = module;
        return connected && moduleBinder != null && moduleBinder.isBinderAlive();
    }

    public boolean isCallbackRegistered() {
        return callbackRegistered;
    }

    /**
     * True when a real registration attempt was made on the current link.
     * The UI uses this to distinguish "waiting" from "not supported".
     */
    public boolean isCallbackRegistrationAttempted() {
        return callbackRegistrationAttempted;
    }

    public FeedbackStatus getFeedbackStatus() {
        return feedbackStatus;
    }

    public boolean hasConfirmation() {
        return feedbackStatus.isConfirmed();
    }

    public String getLastError() {
        synchronized (lock) {
            return lastError;
        }
    }

    private boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    private void bindInternal(boolean fallback) {
        synchronized (lock) {
            if (!active || bindRequested || activeConnection != null) {
                return;
            }
        }
        final Connection connection = new Connection();
        synchronized (lock) {
            activeConnection = connection;
        }

        Intent intent = new Intent();
        if (!fallback) {
            intent.setAction(ACTION_TOOLKIT);
        }
        intent.setPackage(MS_PACKAGE);

        boolean ok = false;
        try {
            ok = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (Throwable throwable) {
            synchronized (lock) {
                lastError = "bindService failed: " + throwable;
            }
            Log.w(TAG, "bindService(" + fallback + ") failed", throwable);
        }

        synchronized (lock) {
            if (activeConnection != connection) {
                return;
            }
            if (ok) {
                bound = true;
                bindRequested = true;
                usingFallback = fallback;
            } else {
                activeConnection = null;
                bound = false;
                bindRequested = false;
            }
        }

        if (!ok) {
            if (!fallback) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        bindInternal(true);
                    }
                });
            } else {
                scheduleReconnect();
            }
        }
    }

    private void releaseBinding(boolean notify) {
        ServiceConnection connection;
        IBinder oldToolkit;
        IBinder oldModule;
        boolean wasConnected;
        boolean wasBound;
        boolean wasCallbackRegistered;
        boolean statusChanged;
        synchronized (lock) {
            connection = activeConnection;
            activeConnection = null;
            oldToolkit = toolkit;
            oldModule = module;
            wasConnected = connected;
            wasBound = bound;
            wasCallbackRegistered = callbackRegistered;
            toolkit = null;
            module = null;
            bound = false;
            bindRequested = false;
            connected = false;
            callbackRegistered = false;
            callbackRegistrationAttempted = false;
            statusChanged = feedbackStatus != FeedbackStatus.UNKNOWN;
            feedbackStatus = FeedbackStatus.UNKNOWN;
        }

        if (wasCallbackRegistered && oldModule != null && oldModule.isBinderAlive()) {
            unregisterCallback(oldModule);
        }
        unlinkDeath(oldToolkit, toolkitDeathRecipient);
        unlinkDeath(oldModule, moduleDeathRecipient);

        if (connection != null) {
            try {
                context.unbindService(connection);
            } catch (Throwable ignored) {
                // Already unbound or service process gone.
            }
        }

        if (notify) {
            if (wasConnected || wasBound) {
                notifyConnection(false);
            }
            if (statusChanged) {
                notifyFeedback(FeedbackStatus.UNKNOWN);
            }
        }
    }

    private void handleConnectionLost() {
        synchronized (lock) {
            // Both toolkit and module death recipients can fire for one lost
            // process. After the first cleanup there is nothing left to
            // release, so do not consume another reconnect slot.
            if (!active) {
                return;
            }
            if (activeConnection == null && !bound && !bindRequested && !connected) {
                return;
            }
        }
        releaseBinding(true);
        scheduleReconnect();
    }

    private void scheduleReconnect() {
        boolean shouldSchedule;
        synchronized (lock) {
            shouldSchedule = active;
        }
        if (!shouldSchedule) {
            return;
        }
        handler.removeCallbacks(reconnectRunnable);
        long delay;
        synchronized (lock) {
            int index = Math.min(connectAttempt, RECONNECT_DELAYS_MS.length - 1);
            delay = RECONNECT_DELAYS_MS[index];
            connectAttempt++;
            lastError = "not connected; reconnect in " + delay + " ms";
        }
        handler.postDelayed(reconnectRunnable, delay);
    }

    private final class Connection implements ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, final IBinder service) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    handleConnected(Connection.this, service);
                }
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isCurrentConnection(Connection.this)) {
                        handleConnectionLost();
                    }
                }
            });
        }

        @Override
        public void onBindingDied(ComponentName name) {
            onServiceDisconnected(name);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    if (isCurrentConnection(Connection.this)) {
                        handleConnectionLost();
                    }
                }
            });
        }
    }

    private boolean isCurrentConnection(ServiceConnection connection) {
        synchronized (lock) {
            return activeConnection == connection;
        }
    }

    private void handleConnected(ServiceConnection connection, IBinder service) {
        synchronized (lock) {
            if (!active || activeConnection != connection || service == null) {
                return;
            }
            toolkit = service;
            bound = true;
            bindRequested = true;
        }
        linkDeath(service, toolkitDeathRecipient);

        IBinder fetched = getModule(service);
        if (fetched == null) {
            boolean alreadyFallback;
            synchronized (lock) {
                alreadyFallback = usingFallback;
            }
            if (!alreadyFallback) {
                retryWithFallback();
            } else {
                handleConnectionLost();
            }
            return;
        }

        synchronized (lock) {
            if (!active || activeConnection != connection) {
                return;
            }
            module = fetched;
            connected = true;
            connectAttempt = 0;
            lastError = "";
        }
        linkDeath(fetched, moduleDeathRecipient);

        boolean registered = registerCallback(fetched);
        synchronized (lock) {
            callbackRegistrationAttempted = true;
            callbackRegistered = registered;
            if (!registered) {
                lastError = "feedback callback registration rejected";
            }
        }
        notifyConnection(true);
    }

    private void retryWithFallback() {
        boolean fallback;
        synchronized (lock) {
            fallback = usingFallback;
        }
        if (fallback) {
            handleConnectionLost();
            return;
        }
        releaseBinding(true);
        handler.post(new Runnable() {
            @Override
            public void run() {
                bindInternal(true);
            }
        });
    }

    // ------------------------------------------------------------------
    // Protocol
    // ------------------------------------------------------------------

    private IBinder getModule(IBinder toolkitBinder) {
        int requestedModule;
        synchronized (lock) {
            requestedModule = moduleId;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(TOKEN_TOOLKIT);
            data.writeInt(requestedModule);
            if (!toolkitBinder.transact(TRANSACT_GET_MODULE, data, reply, 0)) {
                return null;
            }
            reply.readException();
            return reply.readStrongBinder();
        } catch (Throwable throwable) {
            synchronized (lock) {
                lastError = "getModule(" + requestedModule + ") failed: " + throwable;
            }
            Log.w(TAG, "getModule failed", throwable);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private boolean registerCallback(IBinder moduleBinder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(TOKEN_MODULE);
            data.writeStrongBinder(callback);
            data.writeInt(CALLBACK_CODE_FAN);
            data.writeInt(1);
            boolean accepted = moduleBinder.transact(TRANSACT_REGISTER_CALLBACK,
                    data, reply, 0);
            if (!accepted) {
                Log.i(TAG, "0x3f7 callback registration was rejected by ms");
                return false;
            }
            // transact() only proves that the call reached the remote binder.
            // A real success is a reply without a remote exception.
            reply.readException();
            return true;
        } catch (Throwable throwable) {
            Log.i(TAG, "0x3f7 callback is not supported by this ms build", throwable);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Best-effort unregister. The documented FYT register call uses flag 1;
     * flag 0 is the matching unregister operation on builds that implement
     * it. Unknown firmware may reject it, so failures are intentionally
     * ignored (the local callback reference and death recipients are still
     * released by {@link #unbind()}).
     */
    private void unregisterCallback(IBinder moduleBinder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(TOKEN_MODULE);
            data.writeStrongBinder(callback);
            data.writeInt(CALLBACK_CODE_FAN);
            data.writeInt(0);
            moduleBinder.transact(TRANSACT_REGISTER_CALLBACK, data, reply, 0);
        } catch (Throwable ignored) {
            // Not supported by this ms build.
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Sends the fan command. Returns true only when the one-way transaction
     * itself was accepted by the remote Binder.
     */
    public boolean setFan(boolean on) {
        synchronized (lock) {
            desiredFanOn = on;
            hasDesiredState = true;
        }
        return sendFan(on, false);
    }

    private boolean sendFan(boolean on, boolean reassert) {
        IBinder moduleBinder;
        int requestedCommand;
        synchronized (lock) {
            moduleBinder = module;
            requestedCommand = cmdId;
        }
        if (moduleBinder == null || !moduleBinder.isBinderAlive()) {
            if (!reassert) {
                synchronized (lock) {
                    lastError = "fan command not sent: ms is not connected";
                }
            }
            return false;
        }

        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(TOKEN_MODULE);
            data.writeInt(requestedCommand);
            data.writeIntArray(new int[]{on ? 1 : 0});
            data.writeFloatArray(new float[0]);
            data.writeStringArray(new String[0]);
            boolean accepted = moduleBinder.transact(TRANSACT_COMMAND, data, reply,
                    FLAG_ONEWAY);
            if (accepted) {
                updateStatusAfterSend(on);
            }
            return accepted;
        } catch (Throwable throwable) {
            if (!reassert) {
                synchronized (lock) {
                    lastError = "fan command failed: " + throwable;
                }
            }
            Log.w(TAG, "fan command failed", throwable);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void updateStatusAfterSend(boolean on) {
        FeedbackStatus next = on ? FeedbackStatus.SENT_ON : FeedbackStatus.SENT_OFF;
        FeedbackStatus previous = null;
        synchronized (lock) {
            if (feedbackStatus == (on ? FeedbackStatus.CONFIRMED_ON
                    : FeedbackStatus.CONFIRMED_OFF)) {
                return;
            }
            if (feedbackStatus != next) {
                previous = feedbackStatus;
                feedbackStatus = next;
            }
        }
        if (previous != null) {
            notifyFeedback(next);
        }
    }

    private void handleFeedback(int[] ints, float[] floats) {
        Boolean on = null;
        if (ints != null && ints.length > 0) {
            if (ints[0] == 1) {
                on = Boolean.TRUE;
            } else if (ints[0] == 0) {
                on = Boolean.FALSE;
            }
        }
        if (on == null && floats != null && floats.length > 0) {
            if (floats[0] == 1f) {
                on = Boolean.TRUE;
            } else if (floats[0] == 0f) {
                on = Boolean.FALSE;
            }
        }
        if (on == null) {
            return;
        }
        FeedbackStatus next = on.booleanValue()
                ? FeedbackStatus.CONFIRMED_ON
                : FeedbackStatus.CONFIRMED_OFF;
        FeedbackStatus previous;
        synchronized (lock) {
            previous = feedbackStatus;
            feedbackStatus = next;
        }
        if (previous != next) {
            notifyFeedback(next);
        }
    }

    // ------------------------------------------------------------------
    // Re-assert
    // ------------------------------------------------------------------

    public void setDesiredState(boolean on) {
        synchronized (lock) {
            desiredFanOn = on;
            hasDesiredState = true;
        }
    }

    public boolean getDesiredState() {
        synchronized (lock) {
            return desiredFanOn;
        }
    }

    public void setReassertEnabled(boolean enabled) {
        synchronized (lock) {
            reassertEnabled = enabled;
        }
        if (enabled) {
            startReassertLoop();
        } else {
            handler.removeCallbacks(reassertRunnable);
        }
    }

    public boolean isReassertEnabled() {
        synchronized (lock) {
            return reassertEnabled;
        }
    }

    public void setReassertIntervalMs(long intervalMs) {
        if (intervalMs < 1000L) {
            throw new IllegalArgumentException("re-assert interval must be >= 1000 ms");
        }
        synchronized (lock) {
            reassertIntervalMs = intervalMs;
        }
        startReassertLoop();
    }

    public long getReassertIntervalMs() {
        synchronized (lock) {
            return reassertIntervalMs;
        }
    }

    /** Called by the service for {@code ACTION_SCREEN_ON}. */
    public void onScreenOn() {
        reassertNow();
    }

    public void reassertNow() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                boolean activeNow;
                boolean enabled;
                boolean connectedNow;
                boolean desired;
                boolean hasDesired;
                synchronized (lock) {
                    activeNow = active;
                    enabled = reassertEnabled;
                    connectedNow = isBinderAliveLocked();
                    desired = desiredFanOn;
                    hasDesired = hasDesiredState;
                }
                if (activeNow && enabled && connectedNow && hasDesired) {
                    sendFan(desired, true);
                }
            }
        });
    }

    private void startReassertLoop() {
        handler.removeCallbacks(reassertRunnable);
        boolean start;
        synchronized (lock) {
            start = active && reassertEnabled;
        }
        if (start) {
            long interval;
            synchronized (lock) {
                interval = reassertIntervalMs;
            }
            handler.postDelayed(reassertRunnable, interval);
        }
    }

    // ------------------------------------------------------------------
    // Binder helpers
    // ------------------------------------------------------------------

    private static void linkDeath(IBinder binder, IBinder.DeathRecipient recipient) {
        if (binder == null || recipient == null) {
            return;
        }
        try {
            binder.linkToDeath(recipient, 0);
        } catch (Throwable ignored) {
            // The remote already died; the next operation will notice.
        }
    }

    private static void unlinkDeath(IBinder binder, IBinder.DeathRecipient recipient) {
        if (binder == null || recipient == null) {
            return;
        }
        try {
            binder.unlinkToDeath(recipient, 0);
        } catch (Throwable ignored) {
            // Not linked or already dead.
        }
    }

    private void notifyConnection(final boolean connectedNow) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                Listener current;
                synchronized (lock) {
                    current = listener;
                }
                if (current == null) {
                    return;
                }
                try {
                    current.onConnectionChanged(connectedNow);
                } catch (Throwable throwable) {
                    Log.w(TAG, "connection listener failed", throwable);
                }
            }
        });
    }

    private void notifyFeedback(final FeedbackStatus status) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                Listener current;
                synchronized (lock) {
                    current = listener;
                }
                if (current == null) {
                    return;
                }
                try {
                    current.onFeedbackChanged(status);
                } catch (Throwable throwable) {
                    Log.w(TAG, "feedback listener failed", throwable);
                }
            }
        });
    }
}
