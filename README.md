<div align="center">

<br/>
<br/>

<img src="app/src/main/res/drawable-nodpi/wordmark.png" alt="Yuno" width="240" />

<hr />

### An ad-free YouTube player for Android

<br/>

[![Latest release](https://img.shields.io/github/v/release/danielkanan/Yuno?style=for-the-badge&labelColor=0d1117)](https://github.com/danielkanan/Yuno/releases)
[![License](https://img.shields.io/github/license/danielkanan/Yuno?style=for-the-badge&labelColor=0d1117)](https://github.com/danielkanan/Yuno/blob/main/LICENSE)
[![Downloads](https://img.shields.io/github/downloads/danielkanan/Yuno/total?style=for-the-badge&labelColor=0d1117)](https://github.com/danielkanan/Yuno/releases)

<br/>

[**Download**](#download) · [**Features**](#features) · [**Building**](#building) · [**Disclaimer**](#disclaimer)

<br/>

</div>

> [!IMPORTANT]
> Yuno is not affiliated with, endorsed by, or connected to YouTube or Google in any way. Use it at your own discretion.

---

<div align="center">

<table width="100%">
  <tr>
    <td width="33%"><img src="docs/screens/home.jpg" alt="Home" width="100%" /></td>
    <td width="33%"><img src="docs/screens/search.jpg" alt="Search" width="100%" /></td>
    <td width="33%"><img src="docs/screens/shorts.jpg" alt="Shorts" width="100%" /></td>
  </tr>
</table>

<h1><a id="features"></a>Features</h1>

<table>
  <tr>
    <td width="50%" valign="top">

#### Playback
- **Search and play** YouTube with no sign-in required.
- **Up to 1080p** — video and audio as separate streams, merged through generated DASH manifests (avoids YouTube throttling).
- **Player controls on the video:** ±10 s skip, draggable scrubber, chapters and SponsorBlock marks, quality and captions; controls auto-hide after 2 s.
- **Mini-player morph** — swipe the player down to minimize (it follows your finger) or swipe the mini-player up to expand; live video in the mini-player.
- **Background audio** with a media notification.
- **Queue** — long-press any video for Play next / Add to queue.
- **Playback speed** (0.5×–3×, optional “remember for every video”) and **audio-only** mode.
- **Repeat one** — optionally restart the current video indefinitely, including in background playback.
- **Return YouTube Dislike** — show community-estimated dislikes beside the dislike control.
- **DeArrow** — use trusted community-submitted titles and generated thumbnails in the player; both community enhancements can be disabled in Playback settings.
- **Community enhancement scheduler** — RYD and DeArrow requests are deduplicated, prioritized, rate-paced, cached locally, and retried after cooldowns. Requests run sequentially off the main thread, so playback is not blocked.
- **SponsorBlock** — per category Skip / Ask / Show / Off, with audio-fade skips and Undo.

#### Community enhancement scheduling
- RYD starts when a video opens. Successful RYD counts and DeArrow branding are cached for 24 hours; empty RYD results are cached for 5 minutes, and failed requests use a 45-second retry cooldown.
- RYD requests are spaced by at least 750 ms, with a local ceiling of 9,000 requests per day. The provider documents limits of 100 requests per minute and 10,000 per day ([usage rights](https://www.returnyoutubedislike.com/docs/usage-rights)).
- DeArrow waits for resolved video details so branding is associated with the correct title, thumbnail, and duration.
- The local cache stores public video IDs and community metadata only; enhancement requests do not send account credentials.

#### Player bar
- While a video is open, the tab bar becomes the **player bar** (−10 · play · +10 · tools): quality, PiP, fullscreen, speed, chapters, and scrub with storyboard preview.

    </td>
    <td width="50%" valign="top">

#### Shorts & feeds
- **Shorts tab** — vertical feed ranked on-device from followed and recently watched channels; only a cold start with no known channels uses YouTube's anonymous public reel. Frosted-glass bar with Like, Comments, Share, and channel subscribe.
- **Shorts like counts** — show YouTube's like count when available; otherwise show a clearly marked Return YouTube Dislike community estimate.
- **Cleaner Shorts feed** — promoted entries are filtered before they reach the reel pager.
- **Shorts enhancement prefetch** — prefetches votes for the next clip and raises the visible/playing Short above speculative requests.
- **Shorts bank** — the next 10 unseen shorts are cached on disk (~100–150 MB) so they start instantly; seen shorts are forgotten and refilled in the background.
- **On-device Home recommendations** — ranks uploads from subscriptions and channels in local watch history using recent channels and title topics; it does not request YouTube's personalized Home feed.
- **Bidirectional watch history** — the Library merges account history into local history when sync is enabled; real future playback sessions can be reported back. Local history stays on-device by default.
- **Library** for watch history, playlists, Watch later, and liked videos.

#### Account & community
- **Optional Google sign-in** — subscriptions, account-history sync (opt-in), likes, subscribes, Save, Watch later, and **comment/reply posting**.
- Session cookies stored **AES-GCM encrypted** (Android Keystore).
- **Comments** with avatars, replies, and likes (signed in).
- **Self-update** from GitHub releases when a newer APK is published.

    </td>
  </tr>
</table>

</div>

---

<div align="center">

<h1><a id="download"></a>Download</h1>

**[Yuno.apk](https://github.com/danielkanan/Yuno/releases/latest/download/Yuno.apk)** — latest release. Open it on your phone and allow installs from your browser; updates install over the previous build.

Publishing: bump `versionName` / `versionCode` in `app/build.gradle.kts`, then run `scripts/publish-apk.sh`.

</div>

---

<div align="center">

<h1><a id="building"></a>Building</h1>

Android SDK (compileSdk 37) and JDK 17+. Android Studio’s bundled JDK works:

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease    # R8-shrunk, debug-signed — judge feel on this build
./gradlew testDebugUnitTest  # InnerTube / parser tests
```

Key paths: `app/src/main/java/com/yuno/` (player, feeds, Shorts, service).

</div>

---

<div align="center">

<h2>Credits</h2>

- [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor): YouTube data, GPL-3.0
- [AndroidX Media3](https://github.com/androidx/media): playback
- [SponsorBlock](https://sponsor.ajay.app): sponsor segments, CC BY-NC-SA 4.0 (planned)
- [Return YouTube Dislike](https://returnyoutubedislike.com): community-estimated dislike counts (attributed; rate-limited API)
- [DeArrow](https://dearrow.ajay.app): community-submitted video titles and thumbnails ([API documentation](https://wiki.sponsor.ajay.app/w/API_Docs/DeArrow))
- [essopsp](https://github.com/essopsp): the idea of a Shorts tab ([#10](https://github.com/deciocrytek/Skipii/pull/10))
- [@o0ir4](https://www.threads.com/@o0ir4): reported the layout on Arabic (right-to-left) phones (0.5.64)
- [nsk-47](https://github.com/nsk-47): found the gap under Appearance on large font sizes ([#24](https://github.com/deciocrytek/Skipii/issues/24), 0.5.65); the fullscreen quality sheet covering the video ([#25](https://github.com/deciocrytek/Skipii/issues/25)) and wider thumbnails ([#27](https://github.com/deciocrytek/Skipii/issues/27)), 0.5.68
- [BaooRaami](https://github.com/BaooRaami): controls on the video ([#28](https://github.com/deciocrytek/Skipii/issues/28)) and the cut-off channel line on feed cards ([#27](https://github.com/deciocrytek/Skipii/issues/27)), 0.5.68
- [usa2525-code](https://github.com/usa2525-code): the What's new sheet before updating ([#30](https://github.com/deciocrytek/Skipii/issues/30)), 0.5.68

<h1><a id="disclaimer"></a>Disclaimer</h1>

Yuno is an independent, sideloaded **YouTube player**. It is **not** associated with Google LLC, YouTube, or any of their services. It is not distributed through the Play Store.

* **No hosting:** Yuno does not host videos; it plays streams from YouTube via [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
* **Your responsibility:** Use aligns with YouTube’s Terms of Service and your local laws. Google may suspend accounts used with unofficial clients.
* **SponsorBlock** data is CC BY-NC-SA 4.0 ([SponsorBlock](https://sponsor.ajay.app)); non-commercial use only.
* **Copyleft:** GPL-3.0 (required by NewPipeExtractor). See [LICENSE](LICENSE).

</div>

---

<div align="center">

<h1><a id="license"></a>License</h1>

This project is licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE).

</div>
