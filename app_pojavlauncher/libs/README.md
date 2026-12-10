# Discord Social SDK

Evara shows Rich Presence through the Discord Android app's bound RPC service.
This is the same transport the `hello-presence` test app proved works on-device.

Bundled files:

| File | Purpose |
| --- | --- |
| `discord_partner_sdk.jar` | Java classes for `com.discord.socialsdk.*` (engine Activity, RPC client, activity models) |
| `libwebrtc.jar` | Classes referenced by the Social SDK jar |
| `../jniLibs/arm64-v8a/libdiscord_partner_sdk.so` | Native Discord Social SDK |
| `../jniLibs/arm64-v8a/libdiscord_bridge.so` | JNI bridge exporting `net.kdt.pojavlaunch.discord.DiscordSdkBridge` |

`DiscordSdkBridge` must keep that exact package/class name: the bridge library
exports `Java_net_kdt_pojavlaunch_discord_DiscordSdkBridge_*` symbols.

The default application ID lives in `DiscordPresenceManager.DEFAULT_CLIENT_ID`.
The app name and icon shown by Discord are server-side properties of that
registered application; the activity text is set locally by Evara.
