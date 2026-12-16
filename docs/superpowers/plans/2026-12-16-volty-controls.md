# Controller settings and visual refresh

## 1. Nearby

Keep existing membership, catalog and invitation commands. Put search first and keep create and join-by-code accessible on narrow panes and at larger font scales. A membership opens from the row, while a catalog row explicitly offers to join. Keep loading, empty, retry and pagination states. Use the same two-tab control for authentication, servers and ride history.

## 2. Controller capabilities

Keep every dashboard layout and selectable indicator identical across hardware. Earlier drafts substituted a battery gauge or voltage for missing PWM. The rider clarified that the selected gauge must stay in place. A missing measurement gets a dash, including the Light peak before the first sample. Keep genuine zero readings.

Use the decoder capabilities plus observed presence when arming alerts. Keep legacy preferences intact across edits. Treat the wheel alarm bit and application thresholds separately.

| Controller | Measured PWM | Calibration | Volty PWM threshold |
| --- | --- | --- | --- |
| VESC | Yes | No | Measured |
| Begode | When reported | One controller with confirmed missing PWM | Measured or published estimate |
| KingSong, InMotion, Veteran, Nosfet, SV Wheel | When reported | No | Measured |
| FarDriver, Teverun, Kelly, Ninebot, Ninebot Legacy | No | No | Unavailable |

Reject unsupported calibration in the editor, restored wizard, live model and save path. A mixed aggregate cannot calibrate a single motor. Keep raw diagnostic reasons, stored history and BLE command paths intact. Filter unsupported temperature alerts and irrelevant motor geometry fields at setup.

## 3. Garage, setup and history

Use a shared set of theme-aware vehicle icons. Distinguish the last recorded ride from live presence. Keep both demos accessible. Show the selected vehicle type’s hint in the wizard. Group consecutive rides by local day and vehicle, with compact rows for recordings without a route. Preserve track previews, attribution, selection, deletion confirmation and independent retries.

## Verification

Run the Android debug build and the complete debug unit suite. On a disposable emulator session check both themes, large text, narrow server lists, vehicle switching, saved choices and ride selection. Verify Bluetooth telemetry on physical devices separately.
