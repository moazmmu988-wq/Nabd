# نَبْض (Nabd)

A luxury voice assistant for Android: an obsidian glass orb framed by a brushed champagne-gold
ring, built to the design tokens and the two animation specs he supplied.

- APK (always the newest build): https://github.com/moazmmu988-wq/Nabd/releases/latest/download/nabd.apk
- Package `com.moaz.nabd`, minSdk 24, targetSdk 35, Kotlin + Compose, no analytics, no third-party SDKs.
- Permissions: `INTERNET` and `RECORD_AUDIO`. Nothing else.

## The motion

Every animation is a pure function of elapsed time (`Orb.kt`), so any instant can be rendered
exactly and photographed in CI:

- `splashFrame` 0-3000ms: the sphere awakens from shadow, the gold ring traces a full 360, the
  molten filaments ripple inside, micro-particles drift inward and dissolve into the halo. Then
  the name نَبْض, then a hold until the home screen has drawn, then a 380ms crossfade onto the
  resting orb at the same geometry (no cut).
- `listeningFrame`: press -> the sphere compresses with spring tension (0-340ms) -> three
  concentric ripple rings from 180ms, staggered 120ms, widening to R*1.81 and fading over 1000ms
  -> gold micro-sparks -> from 2000ms the burst repeats every 2200ms as the listening loop.
- `restFrame` / `thinkingFrame` / `speakingFrame`: calm filaments at rest, a slowly turning ring
  while it thinks, filaments pulsing with the voice while it speaks.

Only transforms, alpha and cached gradient shaders are animated; there is no blur filter and no
per-frame shader allocation beyond the halo. `animator_duration_scale = 0` jumps to the end state.

## Voice

Tap the orb: it records 16 kHz mono PCM, wraps it in a WAV, sends it to Gemini with the system
prompt, and speaks the reply with the device's Arabic TTS. Tap again to stop (auto-stop at 20s).

The key is injected at build time (`-Pnabd.geminiKey=...` from the `GEMINI_API_KEY` Actions
secret) and read in one place, `Gemini.BASE`, so a proxy can replace the direct API call without
touching anything else. Model ids are resolved against the live model list because Google retires
them (`gemini-2.5-flash` already answers 404 for new keys).

## Tests

`GeminiLiveTest` makes a real text exchange and a real audio exchange with the live API from the
device. `FlowTest` drives the app with real taps. `SplashTest` / `OrbTest` pin the motion at exact
instants and photograph each stage. `UnitTest` covers the WAV header, reply sanitising and model
choice.
