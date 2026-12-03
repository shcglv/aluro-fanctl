---
name: Bug report
about: Report a reproducible problem with Aluro Fan
title: '[bug] '
labels: bug
assignees: ''
---

## Checklist

- [ ] I am using a build from the official GitHub Releases page (or a
      self-built APK from the current `main`).
- [ ] I searched existing issues and did not find a duplicate.
- [ ] I removed personal data from logs and screenshots (account names, paths,
      IP addresses, serial numbers, navigation/overlay fragments).

## Device and firmware

- Head unit model / vendor:
- FYT platform (UIS7862 / UIS7865 / UIS7870 / other):
- Android version and build number:
- MCU version (usually shown in the head unit's system settings):
- Screen resolution and density (`wm size`, `wm density` if known):
- System language (EN / RU / other):

## App version

- Aluro Fan version (System → About):
- Installed from (GitHub Release / self-built):
- Preset in use (Quiet / Standard / Hot / Custom):
- AUTO enabled? (yes / no)
- Manual mode active when the problem happened? (yes / no)

## What happened

**Steps to reproduce**

1.
2.
3.

**Expected behaviour**

<!-- What you expected the fan, the badge or the screen to do. -->

**Actual behaviour**

<!-- What actually happened. Mention the badge text if it matters
     (Running / Command sent / Off / Overheat / Paused: ignition off). -->

**When did it start**

<!-- After an update, after changing a preset, after a reboot, randomly, etc. -->

## Diagnostics

- System link state (System → Binder link): Connected / No connection
- MCU confirmation 0x3f7: received / sent, not confirmed / not supported / waiting
- Last ACC OFF / ACC ON timestamps (System → Ignition events):
- Thermal zones (Sensors screen, or the command below):

```bash
for z in /sys/class/thermal/thermal_zone*; do echo "$z: $(cat $z/type) $(cat $z/temp)"; done
```

## Logcat

<!--
Capture only the relevant lines and sanitize them first:

  adb logcat -d | grep -iE "AluroFan|com.aluro.fanctl" > fanctl-log.txt

Remove account names, file paths, IP addresses and device identifiers before
attaching. If ADB is not available, say so clearly.
-->

```text
(paste sanitized logcat lines here)
```

## Screenshots

<!-- Optional. Crop to the app window; no system bar, no overlays, no personal
     information. The Sensors screen is often the most useful one. -->

## Anything else

<!-- Workarounds you found, other installed fan-control apps, whether the stock
     fan switch in the firmware settings is enabled, etc. -->
