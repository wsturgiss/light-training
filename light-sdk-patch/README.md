# light-sdk-patch

Local changes to the vendored Light SDK, kept as a patch so `sdk/` and `plugin/` stay
identical to Light's release. `tool/` on this branch needs the patch to build.

| Patch | What it adds |
|---|---|
| `bluetooth-le.patch` | The `bluetooth-le` capability and `lightContext.ble` (`LightBle`): permission prompt, following Bluetooth being switched on or off, bonded devices, scan, connect, discover services, subscribe, write. Nothing in it is specific to one device. |

```sh
scripts/sdk-patches.sh apply
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
scripts/sdk-patches.sh revert     # before committing
```

`scripts/sdk-patches.sh check` says whether the SDK is pristine or patched. To change the
patch, apply it, edit the files in `sdk/` or `plugin/`, then run
`scripts/sdk-patches.sh regen bluetooth-le`.

Without the patch the build stops at `lighttool.toml`, because the released SDK doesn't know
the `bluetooth-le` capability.

Builds with the patch can only be sideloaded. Light's builder uses the released SDK.

When light-sdk ships Bluetooth LE, delete this directory and `scripts/sdk-patches.sh`, and
move `LightBleHeartRateStraps` in `tool/` to the released API.
