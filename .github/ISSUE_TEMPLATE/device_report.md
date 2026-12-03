---
name: Device report
about: Share thermal zones and 0x3f7 behaviour for a new FYT head unit
title: '[device] '
labels: device-report
assignees: ''
---

Thanks for helping map real FYT hardware. This report tells the project whether
a new head unit is compatible, which thermal zones exist and whether the MCU
confirms fan commands with `0x3f7`.

## Checklist

- [ ] The app is installed and working (or at least starts).
- [ ] I removed personal data from logs and screenshots (account names, paths,
      IP addresses, serial numbers, navigation/overlay fragments).
- [ ] This exact model/firmware is not already covered by an existing device
      report.

## Device and firmware

- Head unit model / vendor:
- FYT platform (UIS7862 / UIS7865 / UIS7870 / other):
- Android version and build number:
- MCU version:
- RAM / storage (optional):
- Screen resolution and density:
- System language (EN / RU / other):
- Aluro Fan version:

## Thermal zones

<!--
Run this on the head unit (ADB shell or a terminal app with root; on most FYT
units the thermal zones are world-readable without root):

  for z in /sys/class/thermal/thermal_zone*; do echo "$z: $(cat $z/type) $(cat $z/temp)"; done

Paste the raw output. Do not edit the values; the project needs the real names
and temperatures.
-->

```text
(paste the thermal zone list here)
```

- Which zone does the app treat as the working temperature (Sensors screen
  shows the selected/priority zone)?
- Are any zones clearly lying (for example a battery zone that is hotter than
  the SoC)?
- Number of zones shown by the app:

## 0x3f7 feedback

- MCU confirmation 0x3f7 (System screen):
  - [ ] received (`CONFIRMED_ON` / `CONFIRMED_OFF`)
  - [ ] sent, not confirmed (`SENT_ON` / `SENT_OFF`)
  - [ ] not supported
  - [ ] waiting / unknown
- Does the fan actually change state when the app sends the command? (yes / no)
- Module / command ids in use (default `4` / `7`, or custom):

## Fan and power behaviour

- Does the stock DUDUOS fan switch exist on this firmware? (yes / no)
- Is it enabled? (yes / no)
- Does the fan run before Aluro Fan is installed? (always / never / via switch)
- Is Aluro Fan in the DUDUOS autostart whitelist? (yes / no)
- Battery optimisation disabled for the app? (yes / no)

## Screenshot of the Sensors screen

<!--
One clean screenshot of Aluro Fan → Sensors with every thermal zone visible.
Crop to the app window: no system bar, no music widget, no navigation overlay,
no personal information.
-->

## Anything else

<!-- Other fan-control apps installed, known firmware quirks, CAN box model,
     whether Aluro Companion is installed, etc. -->
