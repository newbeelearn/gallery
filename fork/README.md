# About this fork

This is [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) with a different front:
one chat for text, pictures, voice and tools, an OpenAI-compatible API server, and no Firebase,
Play services, ML Kit or Gemini Nano. It is not made or endorsed by Google.

## Where things are

| Path | What it holds |
|---|---|
| `Android/src/app/fork.gradle` | All build changes. Upstream's `build.gradle.kts` applies it on its last line. |
| `Android/src/app/src/fork/java` | The app: `ui`, `server`, and `bridge` |
| `Android/src/app/src/fork/kotlin` | Do-nothing stand-ins for the removed Google libraries |
| `Android/src/app/src/fork/AndroidManifest.xml` | Adds this app's screens, removes Google's services |
| `Android/src/app/src/testFork` | Tests of the API server |
| `fork/smoke` | The emulator test |

Apart from that last line in `build.gradle.kts` and the files in `.github/workflows`, no upstream file
is changed. Keep it that way: it is what makes merging easy. Most code that calls upstream's
engine is in `bridge`, so look there first when an upstream change breaks the build.

## Building

Actions → **Build APK (manual)** → Run workflow. Tick *smoke test* to also try the app on an emulator.
The build stops if a removed Google library comes back.

## Getting upstream's changes

Actions → **Sync upstream (manual)** → Run workflow. It merges the newest upstream release into a new
`sync/…` branch. Build that branch, then open a pull request **into this repository** and merge it with
**Create a merge commit**. Squashing or rebasing would bring the same conflicts back every time.

If the build fails after a sync:

- *Unresolved reference* in `com.google.mlkit`, `com.google.firebase` or `androidx.xr`: upstream uses
  something new from a removed library. Add it to the matching file in `src/fork/kotlin`.
- Errors in `src/fork/java`: upstream changed something this app calls.

## The API server

Off until started in the **Server** tab. By default only apps on the phone can connect. With
*Allow other devices* on, the network can too, and every request needs the API key. The connection is plain
HTTP.

`GET /v1/models` and `POST /v1/chat/completions`, with streaming, pictures (`data:` URLs), WAV audio,
tools, `response_format` and `stop`. Requests run one at a time. Token counts are close, not exact.
