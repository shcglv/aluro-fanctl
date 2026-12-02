package com.aluro.fanctl;

/**
 * Android-resource mapping for {@link StatusPresentation}.
 *
 * <p>Both the activity and the widget call these helpers, so the same badge
 * wording and the same indicator colours are guaranteed. The class has no
 * Android imports; it only references the generated resource ids.</p>
 */
public final class StatusUiMap {

    private StatusUiMap() {
        // Static mapping.
    }

    public static int badgeLabelRes(StatusPresentation.Badge badge) {
        if (badge == null) {
            return R.string.badge_waiting;
        }
        switch (badge) {
            case RUNNING:
                return R.string.badge_running;
            case COMMAND_SENT:
                return R.string.badge_command_sent;
            case OVERHEAT:
                return R.string.badge_overheat;
            case PAUSED:
                return R.string.badge_paused;
            case NO_LINK:
                return R.string.badge_no_link;
            case OFF:
                return R.string.badge_off;
            case WAITING:
            default:
                return R.string.badge_waiting;
        }
    }

    public static int badgeColorRes(StatusPresentation.Tone tone) {
        if (tone == null) {
            return R.color.text_secondary;
        }
        switch (tone) {
            case ACCENT:
                return R.color.accent;
            case DANGER:
                return R.color.danger;
            case WARNING:
                return R.color.warning;
            case MUTED:
            default:
                return R.color.text_secondary;
        }
    }

    public static int dotResource(StatusPresentation.Dot dot) {
        if (dot == null) {
            return R.drawable.widget_dot_off;
        }
        switch (dot) {
            case ON:
                return R.drawable.widget_dot_on;
            case WARNING:
                return R.drawable.widget_dot_warn;
            case ALERT:
                return R.drawable.widget_dot_alert;
            case OFF:
            default:
                return R.drawable.widget_dot_off;
        }
    }
}
