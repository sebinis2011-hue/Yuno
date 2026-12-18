# Yuno Engine: architecture and staged implementation

Status: design approved for approach B; implementation is intentionally staged.
Base: `feature/yuno-shield-foundation-20261217`.
Target device profile: Android 16, ARM64 first; preserve current Yuno playback behavior.

## Goal

Build a Yuno-owned playback core that presents one coherent playback session and combines the strongest reusable parts of AndroidX Media3 and the VLC multimedia ecosystem. NewPipe Extractor remains the default YouTube stream provider.

This is not a source-code merge of ExoPlayer and LibVLC. Their internal demuxer, decoder, clock, and renderer pipelines are not interchangeable through the public Android APIs. Yuno owns the contracts, routing policy, session state, event model, and adapters; third-party libraries supply selected capabilities behind those contracts.

## Repository findings (main and current development base)

- The app is already AndroidX Media3 based. The current build uses Media3 1.10.1, NewPipe Extractor 0.27.1 on the Shield development base, Sherpa-ONNX 2.0.2, minSdk 26, targetSdk 36, compileSdk 37, Java 17, and ARM release ABIs.
- NewPipe Extractor is already integrated. `PlaybackService.kt` contains `YouTubeMediaSourceFactory`, consumes cached `StreamInfo`, handles live DASH/HLS, chooses separate audio/video streams, builds adaptive DASH representations, and merges audio/video with `MergingMediaSource`.
- `PlaybackService` owns the ExoPlayer and MediaSession. It also coordinates stream recovery, watch-time reporting, SponsorBlock skipping, playback speed, and resume state.
- `AvSync.kt` provides a custom video renderer and `TeeAudioProcessor` audio sink. The tee feeds `LocalAudioAnalysisTap` in `LocalAudioAI.kt`, which supplies bounded PCM windows to Whisper.
- `PlayerState.kt`, `Captions.kt`, `SponsorBlock.kt`, `Shorts.kt`, and the MediaSession are consumers of the current player contract. They must not be broken or rewritten as part of the first engine step.
- PR #23 is still a draft against `feature/yuno-shield-foundation-20261217`; this architecture branch starts from that base branch and does not merge or alter PR #23.

## Technical conclusions

### Media3 is the session and DRM foundation

Media3 already exposes supported extension points for custom `MediaSource`, `MediaSource.Factory`, `DataSource`, `Extractor`, `Renderer`, `TrackSelector`, and `LoadControl`. Use these instead of forking ExoPlayer or rebuilding its timeline and playback clock.

Widevine must remain on the Media3/Android `MediaDrm` path with valid service authorization and license responses. Protected samples must not be handed to LibVLC or an untrusted native decoder. No DRM bypass, key extraction, or stripping is in scope.

### NewPipe is a provider, not a player

Normalize NewPipe output into a Yuno-owned stream catalog. Preserve:
- progressive, DASH, and HLS delivery method;
- separate audio, video-only, and muxed streams;
- MIME type, codec, resolution, frame rate, bitrate, language and audio-track identity;
- request headers and URL expiry/re-extraction information where available;
- subtitles, duration, live status, and short-form metadata.

The current NewPipe `StreamInfo` exposes audio streams, video streams, video-only streams, DASH/HLS manifest URLs, subtitles, duration, and short-form status. Keep extraction isolated from playback so future extractor changes do not leak into the engine API.

### VLC reuse boundary

LibVLC for Android is a full playback library with a public `LibVLC` / `MediaPlayer` API. Its public API is not a general-purpose export of internal demuxed packets, decoder objects, and renderer components that can be plugged directly into Media3. Therefore, do not promise a literal LibVLC-demuxer-inside-ExoPlayer integration.

Approach B should first reuse Media3's extensibility and, only where a measurable format gap exists, prototype a native demuxer/decoder bridge behind Media3's `Extractor` / `Renderer` contracts. FFmpeg-based Media3 decoder extensions are a possible first experiment for unsupported unencrypted audio formats. A custom FFmpeg demuxer-to-Media3 Extractor bridge is technically possible but not directly supported by Media3 and has no upstream sample implementation.

If Yuno later needs the complete LibVLC pipeline for a format Media3 cannot handle, that can be an isolated compatibility module behind Yuno's engine contract. It is not the same as merging LibVLC internals into the Media3 pipeline, and it must not be used for Widevine content.

### Audio and Whisper

Preserve the existing Media3 `TeeAudioProcessor` path as the default PCM tap. Yuno's audio-analysis contract should receive bounded PCM chunks, sample rate, channels, media ID, playback timestamp, and playback speed. It must not block the playback thread, retain unbounded buffers, or duplicate large PCM arrays unnecessarily.

Any native decoder experiment must prove it can provide equivalent PCM timing and cleanup before it can replace or supplement the current tap.

### Video and Android lifecycle

Preserve the current `SyncedRenderersFactory`, `SyncedVideoRenderer`, `AvSync` clock correction, video surface lifecycle, MediaSession, audio focus, wake mode, and service-owned playback. A new engine must release native resources deterministically on stop, error, service destruction, and surface detach.

## Target architecture

```text
Yuno UI / Shorts / MediaSession / History / SponsorBlock / Captions
                              |
                     Yuno Playback API
                              |
                  Yuno Engine Core + Session
           (clock, state, events, queue, recovery, policy)
                              |
                  Unified Stream Catalog
                              |
                NewPipe YouTube Provider
                              |
                      Media Pipeline
                              |
       +----------------------+----------------------+
       |                      |                      |
 Media3 Sources          Yuno Native Bridge      Optional VLC
 DASH / HLS / HTTP       custom Extractor /      compatibility
 MediaDrm / Widevine     Decoder / Renderer      module (clear only)
 MediaCodec              only when validated     isolated
       |                      |                      |
       +----------------------+----------------------+
                              |
            Unified tracks / subtitles / audio PCM
                              |
                Whisper / UI / timeline features
```

The optional VLC compatibility module is a future escape hatch, not the default path and not a second player exposed to the UI. The first release of Yuno Engine should remain on the current Media3 pipeline while the Yuno-owned contracts are introduced.

## Staged implementation

### Phase 0 — this architecture branch

Document the boundaries and compatibility rules. No playback behavior, dependencies, UI, or DRM path changes.

### Phase 1 — Yuno-owned core facade

Introduce a small engine contract and a Media3 adapter around the existing player construction. Keep the same ExoPlayer instance, source factory, listeners, MediaSession, audio tap, and renderers. The first change must be behavior-preserving and have unit tests for command/state/event mapping.

### Phase 2 — stream-provider boundary

Move the NewPipe-to-Yuno mapping behind a provider interface without changing the existing stream-selection policy, generated DASH manifests, URL refresh logic, or fallback behavior. Add contract tests for muxed, separate audio/video, DASH, HLS, live, missing streams, and expired URLs.

### Phase 3 — native capability proof

Create a separate experimental branch/module to benchmark an FFmpeg-based Media3 decoder extension and, if needed, a custom native demuxer-to-Media3 Extractor bridge. Compare format coverage, startup time, seek accuracy, memory, CPU, thermal behavior, and PCM output on ARM64. Do not add native libraries to the production APK until the proof passes.

### Phase 4 — VLC compatibility evaluation

Only if Phase 3 leaves a real gap, evaluate a LibVLC compatibility adapter for clear, non-DRM streams. It must preserve seek, duration, audio focus, subtitle selection, surface lifecycle, error reporting, and PCM capture. Keep it behind a feature flag and retain the Media3 path as rollback.

### Phase 5 — controlled rollout

Enable only after CI and device tests pass. Keep the previous player path available until the new core has survived real playback sessions on Android 16.

## Required regression matrix

- YouTube muxed progressive video.
- Separate audio/video with generated DASH and automatic quality switching.
- HLS and DASH live streams, including reconnect and seek behavior.
- Expired URL / HTTP 403 re-extraction and resume at the same position.
- Shorts portrait playback, next-item transition, feed cache, and surface detach/reattach.
- Widevine-authorized DASH/HLS test content on a device that supports the requested security level.
- Captions: creator subtitles, auto-generated captions, translated captions, and track switching.
- Whisper: PCM tap, pause/resume, seek, video transition, native recognizer release, and no playback-thread blocking.
- SponsorBlock: marks, automatic skip, undo, seeking into a segment, and background playback.
- MediaSession: notification, headset controls, background audio, audio focus, and service destruction.
- Memory, startup time, dropped frames, A/V sync, and thermal behavior on the Vivo V2436 / Android 16.

## License and distribution gate

The repository is already GPL-3.0 because it includes NewPipe Extractor. Media3 is Apache-2.0. LibVLC's Android engine is LGPLv2 while the VLC Android application has GPL terms. Any native FFmpeg/VLC addition must record exact versions, licenses, notices, source-offer/relinking obligations where applicable, ABI packaging, and APK size before distribution. This document is an engineering plan, not legal advice.

## Source references

- Media3 customization: https://developer.android.com/media/media3/exoplayer/customization
- Media3 DRM: https://developer.android.com/media/media3/exoplayer/drm
- Media3 supported formats: https://developer.android.com/media/media3/exoplayer/supported-formats
- NewPipe Extractor StreamInfo: https://teamnewpipe.github.io/NewPipeExtractor/javadoc/org/schabi/newpipe/extractor/stream/StreamInfo.html
- VLC Android / LibVLC: https://github.com/videolan/vlc-android
- Media3 native demuxer bridge discussion: https://github.com/androidx/media/issues/2551
