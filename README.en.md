# ZZZ Scanner for Android

An Android port of https://github.com/AleXu224/zzz_packet_capture (MIT, © 2026 Squizel).
PCAPdroid (1.8.6+, no root) captures the game traffic. The app receives it over local TCP
(127.0.0.1:45123), decrypts it, and exports agents, W-Engines and drive discs in ZOD format.

This is an unofficial tool. A ban cannot be ruled out; use it at your own risk.

## Usage
1. Install PCAPdroid and zzz-scanner.apk. Turn off other VPNs.
2. Close the game. In ZZZ Scanner, choose your region and tap "Start scanning".
3. Confirm the PCAPdroid prompts (capture control and VPN).
4. Start the game and log in. Wait until your character appears.
5. Return to the app, tap "Stop", then copy, share or save the JSON.

The button at the top of the screen switches between English and Russian.

If Android closes the apps while you play, lock both in the recent apps list or remove their
battery restrictions.

## Building
`./build.sh` (Ubuntu/Debian packages: android-sdk-platform-23 aapt apksigner zipalign
dalvik-exchange openjdk). A new signing key is generated if `debug.keystore` is missing.

## Test (synthetic session)
    javac -encoding UTF-8 -d /tmp/t src/dev/zzzscan/core/*.java test/PipelineTest.java && java -cp /tmp/t PipelineTest

## Game updates
The app fetches datamine.json and nap.json from the original repository at startup. If the game
changes the algorithm itself, the code has to be updated.

## Android client key
The Android client creates client_rand_key from seed = -1, not from the current time as the PC
client does.

## Differences from the original
Re-login and reconnection are handled, duplicates are removed, unknown items are skipped instead of
causing a crash, and there are "Share" and "Save to file" actions. The --refresh-seed command was not
ported.

## Not verified
Decryption has been checked against a single capture from one Android client (Europe region).
