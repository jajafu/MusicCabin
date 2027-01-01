# MusicCabin 變更日誌 / Changelog

本檔案記錄 `MusicCabin` 專案自 `13.6.0` 起的客製功能、修正與建置變更。上游 Metrolist 的同步內容未在此重複列出。

This file records project-specific features, fixes, and build changes in `MusicCabin` from `13.6.0` onward. Upstream Metrolist synchronization changes are not repeated here.

## 13.8.33

### 中文

- 為 **GMS 版**加入可選的**私有 GitHub Release App 內線上更新**支援（公開原始碼不保留任何私有網址或憑證）：
  - 在 `app/build.gradle.kts` 透過建置環境變數／GitHub Secrets（`GMS_UPDATER_API_BASE`、`GMS_UPDATER_TOKEN`）於建置期注入 `BuildConfig`；未設定時 GMS 更新器自動維持關閉，不影響一般自行編譯使用。
  - 更新 `Updater` 支援私有 GitHub Releases API 驗證標頭、辨識 `MusicCabin-v*-car-gms.apk` 資產，並以 GitHub API asset 端點下載私有資產且於重導向至檔案主機時自動剝除 `Authorization` 標頭；於 `app/src/gms/AndroidManifest.xml` 補上 `REQUEST_INSTALL_PACKAGES` 權限供 GMS 覆蓋安裝。
  - 擴充 `.github/workflows/build-debug.yml` 手動發版選項，可分別勾選發佈公開 FOSS Release 與私有 GMS Release（支援自訂 `GMS_RELEASE_*` 金鑰或自動沿用現有 `RELEASE_*` 發佈金鑰，GMS APK 直接發佈至私有 Repo，不留公開 Actions Artifact）；版本 code 359，無資料庫 schema 變更。

### English

- Added optional **private GitHub Release in-app updates** for **GMS builds** without storing any private URLs or credentials in the public source tree:
  - `app/build.gradle.kts` injects `UPDATER_API_BASE` and `UPDATER_TOKEN` into `BuildConfig` from build-time environment variables / GitHub Secrets (`GMS_UPDATER_API_BASE`, `GMS_UPDATER_TOKEN`), enabling `UPDATER_AVAILABLE` on GMS only when configured.
  - Updated `Updater` to send authenticated GitHub API headers when a token is configured, recognize `MusicCabin-v*-car-gms.apk` assets, fetch private release assets through GitHub's API asset endpoint, strip `Authorization` on storage redirects while preserving `Range` resume, and declared `REQUEST_INSTALL_PACKAGES` in `app/src/gms/AndroidManifest.xml`.
  - Extended `.github/workflows/build-debug.yml` with `workflow_dispatch` toggles to publish the public FOSS release and/or build and publish the GMS release directly to a private repository (supporting optional `GMS_RELEASE_*` keystore overrides or falling back to existing `RELEASE_*` secrets, without uploading a public Actions artifact); version code 359, no database schema change.

## 13.8.32

### 中文

- 改善 **TV 與手機相框 KTV 影片模式（MV）**進出相框頁面時的音訊連續性與偶發從頭重播問題：
  - **消除進出相框時的 `AudioTrack` 重建斷訊**：固定播放器的 `AudioAttributes` 為 `AUDIO_CONTENT_TYPE_MUSIC`（不再於 `MOVIE` 與 `MUSIC` 之間反覆切換而觸發 Media3 `DefaultAudioSink.reconfigureAndFlush()`），並在歌曲已掛載 MV 視訊軌期間維持 Audio Offload 狀態穩定與等冪檢查，避免退出與重新進入相框時發生短暫斷音。
  - **新增相框 MV 模式 5 秒退出寬限期**：退出相框 KTV 或短暫切換相片／影片模式時，延遲 5 秒才停用視訊軌；若於 5 秒內重新進入相框 KTV，可直接重用進行中的硬解視訊軌無縫續播，逾時後再靜音停用視訊軌且不影響音訊輸出。
  - **修正進出相框與 MV 重建時偶發音樂從頭重播（跳回 0:00）**：
    - 在 `replaceMediaItemForVideoState()` 重建 `MergingMediaSource` 期間略過合成的 `onMediaItemTransition` 與暫態 `STATE_ENDED` 回呼，避免隨機播放／單曲循環／清單循環或音訊退回保護被誤清空而跳回開頭。
    - 加入 `VideoTransitionPositionGuard`，在 MV 重建、重試或退回純音訊期間若播放器暫時回報 `0 ms`，自動保留切換前的實際播放進度。
    - 將 `MergingMediaPeriod` 重開視訊軌時可能拋出的 `"Children enabled at different positions"` 與 `IllegalMergeException` 納入 `isVideoTrackError()`，改由原進度平順退回純音訊播放而不清快取重試；版本 code 358，無資料庫 schema 變更。

### English

- Improved audio continuity and eliminated intermittent restarts to `0:00` when exiting and re-entering **Photo Frame KTV in MV (video) mode** on both Android TV and phone:
  - **Eliminated `AudioTrack` flush dropouts on frame enter/exit**: Kept player `AudioAttributes` fixed at `AUDIO_CONTENT_TYPE_MUSIC` instead of toggling between `MOVIE` and `MUSIC` (which triggered Media3's `DefaultAudioSink.reconfigureAndFlush()`), made `setOffloadEnabled()` idempotent, and avoided mid-song offload bounces while a `MergingMediaSource` is attached.
  - **Added a 5-second Photo Frame MV release grace window**: Exiting Photo Frame KTV or briefly toggling between Photo and MV modes now keeps the video track warm for 5 seconds so quick re-entry rebinds the live hardware decoder seamlessly with zero audio glitch, and cleanly disables video decoding afterward without disturbing audio.
  - **Fixed intermittent restarts to `0:00` during MV transitions and fallbacks**:
    - Ignored synthetic `onMediaItemTransition` and transient `STATE_ENDED` callbacks fired synchronously during in-place `replaceMediaItemForVideoState()` rebuilds so shuffle/repeat handlers and fallback guards are not disrupted.
    - Added `VideoTransitionPositionGuard` to preserve the pre-transition playback position if a transient video error or rebuild reports `0 ms` before `STATE_READY`.
    - Classified `MergingMediaPeriod`'s `"Children enabled at different positions"` `IllegalStateException` and `MergingMediaSource.IllegalMergeException` in `isVideoTrackError()` so re-enabling a non-seekable video track falls back cleanly to audio-only at the current position instead of clearing cache and retrying; version code 358, no database schema change.

## 13.8.31

### 中文

- 強化「**無線麥克風**」主機端即時人聲美聲 DSP 與空間殘響預設（零額外乾聲延遲、零記憶體配置熱路徑，維持近距離防嘯叫安全餘裕）：
  - **新增 4 種即時「人聲美聲風格（`WirelessMicVocalPreset`）」**：
    - **自然原音**：保留原始人聲，提供基礎清晰度與響度平衡。
    - **錄音室美聲（預設）**：二階 Butterworth 85 Hz 高通（濾除車廂低頻轟鳴）、胸腔低頻加厚（185 Hz）、車廂悶聲消除（420 Hz 衰減）、人聲臨場感提亮（2.8 kHz）與柔順空氣感高頻，搭配即時**動態去齒音（6.5 kHz 零相位帶通減法）**與**偶次諧波暖聲激勵器（附 25 Hz 去直流）**，讓手機收音也能呈現貼耳飽滿的錄音室質感。
    - **磁性暖聲**：強化 160 Hz 胸腔磁性厚度、柔化高頻刺耳感並提高暖聲激勵與電台級平滑壓縮，特別適合車內深沉／菸嗓歡唱。
    - **清亮通透**：115 Hz 俐落低切、深層去悶（380 Hz）與清亮高頻（3.1 kHz／6.5 kHz）並加強去齒音，輕鬆穿透伴奏不糊聲。
  - **擴充空間殘響並升級混響清澈度（`WirelessMicKtvEffect`）**：在原有「KTV 包廂／經典回音／演唱會」之外，將空間模式標題調整為「空間殘響與回音（關閉）」並新增無彈跳回音的**錄音棚（緊實自然室感）**與**暖聲殘響（細膩板式人聲尾韻）**共 6 種空間模式，於殘響輸入加入 220 Hz Abbey Road 式高通濾波避免低頻胸聲讓殘響變混濁，且切換模式關閉殘響／回音時自動清空延遲緩衝避免殘留舊尾音；所有美聲風格與空間模式皆同步支援手機／車機主機頁、相框 KTV／相框 KTV 2 設定面板與 Android TV 介面；版本 code 357，無資料庫 schema 變更。
- 最佳化 **Android TV 相框 KTV** 控制列圖示排版：縮小 TV 控制列按鈕間距與內距並加入依螢幕寬度自動單排收斂機制，即使同時顯示歌詞微調、人聲消除、MV 切換、畫質標籤與無線麥克風等全部按鈕，也能穩定維持在單排不擠落至第二排。
- 記憶**相框 KTV**（含相框 KTV、相框 KTV 2 與 Android TV 相框 KTV）的照片輪播／MV 影片播放模式：切換為影片模式後，退出回上一頁或重新開啟 App 再進入相框 KTV 時，會保持上次選擇的模式而不自動重置回相片模式；離開相框頁面時仍正常釋放視訊解碼。

### English

- Enhanced **Wireless Microphone** real-time vocal beauty DSP and studio space presets (zero added dry-vocal latency, zero-allocation hot path, preserving anti-howling margin):
  - **4 real-time Vocal Beauty Presets (`WirelessMicVocalPreset`)**:
    - **Natural**: Clean, uncolored baseline voice with gentle clarity and vocal leveling.
    - **Studio Vocal (default)**: 2nd-order 85 Hz Butterworth high-pass (cabin rumble cut), 185 Hz chest warmth, 420 Hz cabin boxiness de-mud cut, 2.8 kHz presence lift, silky air shelf, real-time **dynamic de-esser (6.5 kHz bandpass subtraction)**, and a **DC-blocked even-order warm harmonic exciter** for intimate studio condenser fullness on handheld phones.
    - **Warm Magnetic**: Rich 160 Hz chest body, velvety high-shelf rolloff, stronger tube-style warmth, and smooth broadcast compression tailored for deep or smoky vocals in cars.
    - **Bright Clear**: Tight 115 Hz high-pass, deeper 380 Hz de-mud cleanup, crisp 3.1 kHz presence & 6.5 kHz air boost, and strong sibilance control to cut cleanly through backing music.
  - **Expanded space reverb presets & cleaner reverb tail (`WirelessMicKtvEffect`)**: Added **Studio** (tight, dense room ambience with zero karaoke slapback) and **Warm Plate** (silky vocal plate reverb with zero slapback) alongside Off, KTV Room, Classic Echo, and Concert Hall (relabeled section to **Reverb & echo**), plus a 220 Hz Abbey Road high-pass filter on the reverb send and automatic delay-line clearing when switching out of echo/reverb modes so stale tails never replay. Available across Phone/Car host UI, Photo Frame KTV / KTV 2 settings, and Android TV; version code 357, no database schema change.
- Tightened **Android TV Photo Frame KTV** control-row icon spacing and button padding with an automatic single-row width fit guard so all toolbar controls (lyrics offset, vocal reduction, MV toggle, resolution pill, wireless mic badge, settings, and hide) stay comfortably on one row without wrapping onto a second line.
- Persisted the **Photo Frame KTV** Photo slideshow / MV video mode selection across Photo frame KTV, Photo frame KTV 2, and Android TV Photo frame KTV: switching to MV mode is now remembered when navigating back and returning or restarting the app, while leaving the frame screen still releases video decoding cleanly.

## 13.8.30

### 中文

- 全面降低「**無線麥克風**」端到端播音延遲（移植 KeyUp 完整版自適應抖動緩衝＋Android 音訊輸出低延遲重構）：
  - **完整移植 KeyUp `external.rs` 自適應抖動緩衝（`WirelessMicJitterBuffer`）**：取消原本偏保守的 20 ms 固定下限與 +35 ms 遲鈍排空門檻，改為極低底線緩衝（`1.5 ms` 餘裕＋單幀長度），加入 8 秒滑動視窗 **Top-2 離群封包過濾**（不因偶發單顆 Wi-Fi 抖動拉高 8 秒延遲）、**二階 PLL 連續微幅追速（±0.3%）＋ 16-tap 窗控 Sinc 多相重取樣**（消除兩機晶振漂移）、**靜音／基頻週期 WSOLA 無縫拼接（誤差 > 4 ms 主動縮回延遲、不變調不爆音）**，以及**基頻週期波形重複補包（PLC）**與 128 樣本平滑交叉淡化。
  - **主機端 `AudioTrack` 低延遲調校與音訊路徑診斷（`AndroidMicAudioOutput`）**：改為自動對齊裝置原生取樣率（`PROPERTY_OUTPUT_SAMPLE_RATE`）與原生 burst 幀數（`PROPERTY_OUTPUT_FRAMES_PER_BUFFER`）以提升 Android FastTrack 命中率，移除啟動前多餘的靜音預塞，以 `setBufferSizeInFrames` 動態縮小有效輸出緩衝（API 31+ 同步設定 `setStartThresholdInFrames`），搭配 underrun 自動微調與 `playbackHeadPosition` 實際水位控管防止緩衝堆積；主機介面（手機／車機與 TV）即時顯示低延遲／標準音訊路徑、取樣率與輸出緩衝毫秒數，並在偵測到藍牙音訊輸出時顯示高延遲提醒。
  - **5 ms 低延遲封包、Wi-Fi 語音 QoS、零配置熱路徑與非同步防嘯叫 FFT**：將 UDP 音訊幀長由 10 ms 縮短為 **5 ms**（維持協議相容），收發端自動對齊主機原生取樣率、於開播前 300 ms 密集校時、UDP socket 設定 `DSCP EF (0xB8)` 對應 Wi-Fi WMM 語音優先佇列、收發熱路徑改為零配置封包編解碼減少 GC 抖動，並將 `WirelessMicFeedbackGuard` 的 4096 點防嘯叫 FFT 分析移至背景執行緒避免拖慢 5 ms 混音迴圈；版本 code 356，無資料庫 schema 變更。

### English

- Major end-to-end latency reduction for **Wireless Microphone** playback (full KeyUp adaptive jitter buffer port + Android low-latency audio pipeline overhaul):
  - **Full KeyUp `external.rs` adaptive jitter buffer (`WirelessMicJitterBuffer`)**: Replaced the conservative 20 ms fixed floor and +35 ms hard-trim threshold with KeyUp's minimal cushion (`1.5 ms` margin + 1 frame), **Top-2 outlier rejection** over the 8-second window (preventing rare Wi-Fi spikes from inflating latency for 8 seconds), **2nd-order PLL continuous micro-speed trim (±0.3%) + 16-tap windowed-sinc polyphase resampling** for clock drift tracking, **silence & pitch-synchronous WSOLA splicing** (actively shrinking excess delay > 4 ms without pitch shift or clicks), and **periodic pitch-matched waveform PLC** with 128-sample crossfades.
  - **Host `AudioTrack` low-latency tuning & audio path diagnostics (`AndroidMicAudioOutput`)**: Queries native `PROPERTY_OUTPUT_SAMPLE_RATE` and `PROPERTY_OUTPUT_FRAMES_PER_BUFFER` to stay on Android's FastTrack path, removes startup silence pre-priming, dynamically shrinks active buffering via `setBufferSizeInFrames` (plus `setStartThresholdInFrames` on API 31+), auto-tunes on underruns, and bounds queue depth via `playbackHeadPosition` to prevent buffer bloat. Host UIs (Phone/Car and TV) now display live low-latency/standard audio path status, sample rate, output buffer size, and a warning when Bluetooth audio output (+150–300 ms) is active.
  - **5 ms framing, Wi-Fi voice QoS, zero-allocation hot path, and off-thread anti-howling FFT**: Reduced UDP audio frame duration from 10 ms to **5 ms** (wire-compatible with v1), matched sender capture rate to host native rate, added burst initial clock-sync pings in the first 300 ms, tagged UDP sockets with `DSCP EF (0xB8)` for Wi-Fi WMM voice priority, eliminated per-packet heap allocations on the 200 Hz send/receive loops, and moved `WirelessMicFeedbackGuard`'s 4096-point FFT analysis off the real-time 5 ms mixer thread; version code 356, no database schema change.

## 13.8.29

### 中文

- 全面強化「**無線麥克風**」近距離外放的防嘯叫與回音抑制能力（改善兩支手機或車內近距離開唱時的嘯叫與迴音累積）：
  - **純 Kotlin 移植 KeyUp 自適應防嘯叫（`WirelessMicFeedbackGuard`）**：於壓縮與 KTV 殘響之前執行零延遲 4096 點 FFT 峰值追蹤（85 ms 視窗、10.7 ms hop），依線性成長斜率、鐘錶級相位穩定度與泛音檢查區分嘯叫與正常長音，自動以 12 組窄陷波濾波器試探（`-12 dB`）並鎖定／加深（`-24 dB`），遇強烈多重嘯叫自動退讓總增益（最多 `-9 dB`），且於主機介面即時顯示壓制中的陷波數量。
  - **近距離防嘯叫加強（`WirelessMicFrequencyShifter`，+5 Hz 移頻）**：新增 12 極全通 Hilbert 轉換單邊帶移頻器，將人聲頻譜微幅平移 +5 Hz 打斷喇叭與麥克風之間的固定頻率聲學正回饋，在兩支手機或車內近距離外放場景下顯著提升不嘯叫餘裕；於手機／車機與 TV 主機端皆提供獨立開關（預設開啟）。
  - **預設麥克風音量提升 2 倍＋小訊號向下擴展防嘯叫**：將主機預設「麥克風總音量」提升為 **200%**（原本 100%，上限擴充至 400%），維持發送端預設 150% 與唱歌時 `+10.9 dB` 響度補償；同時於壓縮器前新增 `-34 dBFS` 向下擴展器（靜止／漏音底噪壓低 `-22 dB`）、噪音閘門門檻調回 `-42 dBFS`、高通改為 100 Hz 並加入柔和 6.5 kHz 高頻滾降，讓正常唱歌音量明顯放大 2 倍的同時，未唱歌時的喇叭漏音不會被放大成嘯叫種子；預設 KTV 殘響強度微調為 40%；版本 code 355，無資料庫 schema 變更。

### English

- Strengthened **Wireless Microphone** anti-howling and close-range speaker feedback suppression for two nearby phones and in-car cabin playback:
  - **Adaptive anti-howling notch guard (`WirelessMicFeedbackGuard`, pure-Kotlin port of KeyUp's `FeedbackGuard`)**: Runs zero-latency 4096-point FFT peak tracking (85 ms window, 10.7 ms hop) ahead of compression and KTV reverb, distinguishing howling from sustained sung notes via straight-line growth, phase stability, and harmonic checks, probing with `-12 dB` narrow notches (up to 12 notches, deepening to `-24 dB` on confirmed feedback and up to `-9 dB` automatic broadband backoff), with live active notch counts surfaced in the host UI.
  - **Close-range anti-howling boost (`WirelessMicFrequencyShifter`, +5 Hz shift)**: Added a zero-latency 12-pole all-pass Hilbert single-sideband frequency shifter (+5 Hz) that breaks fixed-frequency acoustic feedback loops when phones and speakers sit close together; exposed with independent toggles (default ON) across Phone/Car and TV host UIs.
  - **2× louder default microphone volume with downward-expanded bleed control**: Raised default host master microphone volume from 100% to **200%** (max widened to 400%) while keeping 150% default sender gain and +10.9 dB vocal makeup gain during singing; paired with a `-34 dBFS` downward expander (`-22 dB` idle floor) ahead of the compressor, `-42 dBFS` default noise gate, 100 Hz high-pass, gentle 6.5 kHz rolloff, and 40% default KTV intensity so singing is 2× louder out of the box without boosting quiet speaker bleed into runaway feedback; version code 355, no database schema change.

## 13.8.28

### 中文

- 改善「**無線麥克風**」收音量偏小與伴奏蓋過人聲的問題，並新增 **KTV 立體聲回音／殘響效果**：
  - **人聲響度增強與立體聲混音（`WirelessMicVocalProcessor`）**：主機端混音器升級為立體聲 `AudioTrack` 輸出，內建 85 Hz 高通濾波（濾除風聲、噴麥與車室低頻雜音）、2.5 kHz 人聲明亮度增強與軟拐點人聲壓縮＋自動補償增益（對一般手機輕唱訊號提升約 +11 dB，高音飆唱時平滑限幅不破音）；同時調整手機收音優先順序（`VOICE_PERFORMANCE` → `MIC` → `UNPROCESSED`）、提高預設收音增益至 150%（範圍 50%–400%）、放寬主機總音量至 300% 與個別歌手音量至 250%，並將噪音閘門門檻調降至 -54 dBFS 避免誤切輕聲演唱。
  - **伴奏音樂音量平衡**：主機端（手機／車機無線麥克風頁、相框 KTV／相框 KTV 2 設定面板與 Android TV）新增「**伴奏音樂音量**」滑桿（10%–100%，預設 65%），有麥克風連線時自動調低背景音樂讓歌聲清晰浮現，不需暫停音樂就能聽見人聲；所有麥克風斷線或關閉主機後自動恢復原音量。
  - **KTV 回音效果**：於主機端即時軟體 DSP 實作 4 種風格（**原聲**、**KTV 包廂**〔預設〕、**經典回音**、**演唱會**）與 **回音強度（0%–100%）** 調整，結合預延遲、阻尼立體聲殘響與暖聲濾波雙聲道回音，適用所有手機、車機與 Android TV 且不增加乾聲延遲；版本 code 354，無資料庫 schema 變更。

### English

- Improved **Wireless Microphone** vocal loudness against backing music and added built-in **stereo KTV echo / reverb effects**:
  - **Vocal loudness chain & stereo mixing (`WirelessMicVocalProcessor`)**: Upgraded the host mixer `AudioTrack` to stereo output with a zero-allocation real-time vocal chain featuring an 85 Hz high-pass filter, gentle 2.5 kHz vocal presence lift, and a soft-knee vocal compressor with ~+11 dB makeup gain (raising typical handheld phone vocals clearly above music while smoothly limiting loud peaks). Also prioritized `VOICE_PERFORMANCE` → `MIC` → `UNPROCESSED` capture sources, raised default sender mic gain to 150% (50%–400%), widened host master volume to 300% and per-singer volume to 250%, and lowered the noise gate threshold to -54 dBFS so soft singing is not choked.
  - **Backing music volume balance**: Added a **Backing music volume** control (10%–100%, default 65%) across Phone/Car Wireless Mic, Photo Frame KTV / KTV 2 settings, and Android TV host screens; automatically reduces backing music while at least one microphone is connected and restores 100% volume once all microphones disconnect or the host stops.
  - **KTV echo / reverb presets**: Added pure-Kotlin real-time stereo KTV reverb + warm band-limited echo with four presets (**Original**, **KTV Room** [default], **Classic Echo**, **Concert Hall**) and an **Echo intensity (0%–100%)** control, working reliably on phones, Android car head units, and Android TV with zero extra dry-vocal latency; version code 354, no database schema change.

## 13.8.27

### 中文

- 新增「**無線麥克風（App 對 App 區域網路收音）**」功能，支援手機與手機（含運行手機版介面的 Android 車機／平板）以及手機與 Android TV 之間在同一個 Wi-Fi 或熱點下連線開唱，無需額外硬體與 HTTPS 憑證：
  - **主機接收端（車機／手機／TV）**：於「設定 → 無線麥克風」、相框 KTV／相框 KTV 2 設定面板、TV 側欄與 TV 相框設定新增「無線麥克風」入口，可一鍵開啟接收，顯示 QR 碼、區域網路位址與 6 位數配對碼（支援換新配對碼與錯誤次數鎖定）；最多支援 **4 支手機**同時連線，透過低延遲 `AudioTrack` 直接與音樂混音播音（不搶佔音樂焦點），並提供麥克風總音量、噪音閘門、個別歌手音量、靜音、移除與即時音量／延遲／網路狀態顯示；相框 KTV 與 MV KTV 待機／收音中亦會於控制列顯示即時麥克風狀態膠囊。
  - **麥克風端（後座乘客手機）**：於「設定 → 無線麥克風」或掃描主機 QR 碼透過 `musiccabin://wireless_mic` 深層連結進入，支援區域網路自動搜尋「附近的主機」或手動輸入位址與 6 位數配對碼；以 `FOREGROUND_SERVICE_MICROPHONE` 前景服務維持鎖屏或切畫面不中斷收音，提供即時音量條、靜音切換、收音增益滑桿與延遲／抖動／封包遺失率監控。
  - **低延遲傳輸架構**：參考 KeyUp 封包與緩衝設計，改採區域網路 UDP 10 ms 未壓縮單聲道 PCM 串流、自適應抖動緩衝（上限 150 ms＋滑順補包）、時脈同步估算與軟限幅混音；版本 code 353，無資料庫 schema 變更。
- 調整相框 KTV／MV KTV 控制列圖示：將「無線麥克風」待機／收音狀態由文字膠囊改為麥克風圖示組（待機顯示淡色 `mic_off`、有人連線顯示亮白 `mic` 並附上人數角標），並將「人聲減弱／消除人聲」圖示（含相框 KTV 2 設定項目）改為側臉說話／斜線關閉圖示組（`voice_speak`／`voice_speak_off`）。

### English

- Added **Wireless Microphone (App-to-App LAN Mic)** support for singing between two phones (including tablet-style Android car head units running the phone UI) as well as phone-to-Android TV over the same Wi-Fi network or hotspot, with no extra hardware or HTTPS certificate setup required:
  - **Host receiver (car head unit / phone / TV)**: Accessible from Settings → Wireless microphone, Photo Frame KTV / Photo Frame KTV 2 settings, TV sidebar, and TV Photo Frame settings; displays a QR code, LAN address, and rotatable 6-digit pairing code (with wrong-attempt lockout). Accepts up to **4 simultaneous phones**, mixes via a low-latency `AudioTrack` alongside music without stealing audio focus, and offers master volume, noise gate, per-singer volume/mute/remove controls, live level/latency/quality telemetry, and a compact KTV overlay status pill while active.
  - **Microphone sender (passenger phone)**: Open Settings → Wireless microphone or scan the host QR code via the `musiccabin://wireless_mic` deep link; supports automatic LAN host discovery ("Nearby hosts") or manual address/code entry, runs in a `FOREGROUND_SERVICE_MICROPHONE` foreground service so singing continues with the screen locked, and provides a live level meter, mute toggle, mic gain slider, and latency/jitter/loss telemetry.
  - **Low-latency transport**: Inspired by KeyUp's packet and jitter buffer design, streams 10 ms mono PCM over LAN UDP with an adaptive jitter buffer (capped at 150 ms with smooth concealment), host clock offset estimation, and soft-clipped mixing; version code 353, no database schema change.
- Updated Photo Frame KTV / MV KTV overlay icons: replaced the wireless microphone status pill with the microphone icon pair (dimmed `mic_off` when waiting, bright `mic` with a connected count badge when active) and switched vocal reduction (including the Photo Frame V2 setting item) to a side-profile speaking-face icon pair (`voice_speak` / `voice_speak_off`).

## 13.8.26

### 中文

- 修復 Android 15／16 在沒有前景播放服務的冷啟動狀態下收到 `VOICE_CONTROL` 語音控制廣播時，`MusicService.onCreate()` 立刻呼叫 `startForeground()` 觸發 `ForegroundServiceStartNotAllowedException` 並中止服務導致回傳 `error` 的問題：改為背景繫結冷啟動遭系統拒絕升前景時繼續完成播放器與 `MediaSession` 初始化、於播放緩衝／啟動期間遭拒時保留播放而不中途停播，並在後續開啟 App 介面繫結服務時自動補升前景；版本 code 352，無資料庫 schema 變更。
- 全面修正語音控制流程與邊界問題：
  - `play_liked`（與空佇列時 `play`）改依自訂／最新收藏順序起播，並改傳單一清單項目避免大型喜愛清單觸發 Binder 上限。
  - `applyMediaItemsAndPlay` 改為等待 `onSetMediaItems` 將新佇列套用至播放器後再 `prepare()`／`play()`，避免冷啟動空佇列提早進 `STATE_ENDED` 被系統終止或暫停中的舊歌短暫出聲。
  - 新增冷啟動還原保護（`ColdStartRestoreGuard`），避免背景延遲還原舊佇列或 `playerState` 覆寫剛下達的語音點歌、播放進度與音量，並防止僅查歌／調音量時誤觸發「開啟時自動播放」；冷啟動時 `now_playing`／`next`／`previous`／`like`／`unlike` 也會先等待佇列還原。
  - `like`／`unlike` 改走同步提交資料庫的 `SET_LIKED` 自訂指令，消除非同步假成功、切歌競態與 Podcast 單集狀態誤判；另修復背景冷啟動收藏歌曲且開啟「收藏時自動下載」時，啟動 `ExoDownloadService` 觸發 `ForegroundServiceStartNotAllowedException` 導致 App 閃退的問題。
  - 修正 `cleanVoiceArtistQuery` 誤砍「胡歌的歌」成「胡」、`play_artist` 多首命中時保留同歌手佇列而非換成混合電台、將線上歌曲寫庫移至 `Dispatchers.IO` 單筆交易、釋放逾時的 `MediaController` future、統一各指令「歌名 - 歌手」語音播報格式與循環模式雙語字串、支援全形 `％` 與簡體「静音」，並同步更新語音控制文件中「允許外部修改收藏」預設開啟之說明。
- 修復 Android 10 車機（如 UIS7862／FYT）背景播放音樂同時搭配導航與測速照相語音播報時，偶發音量卡在降音（Ducking）狀態無法自動恢復或被系統雙重降音的問題：
  - 於 `PlaybackAudioFocusState` 區分完整焦點（`hasFullAudioFocus`）與降音狀態（`isDucked`），讓使用者手動播放／切歌或切回前景播放時可重新向系統請求 `AUDIOFOCUS_GAIN` 恢復全音量，同時為自動切下一首保留 15 秒寬限時間避免搶斷進行中的導航語音。
  - 新增 18 秒 Duck 逾時防呆 Watchdog，若系統漏送 `AUDIOFOCUS_GAIN` 且播放器仍在播放，會自動重新請求焦點恢復音量；並於 `AudioFocusRequest` 設定 `setWillPauseWhenDucked(true)` 避免 Android 8+ 系統層與 App 軟體降音疊加造成雙重降音或舊音軌增益卡死，同時補齊焦點狀態轉移與有效音量診斷日誌。

### English

- Fixed cold-start `VOICE_CONTROL` broadcasts failing with `error` on Android 15/16 when no foreground playback service is running: `MusicService.onCreate()` no longer aborts and stops itself when `startForeground()` throws `ForegroundServiceStartNotAllowedException` during a background bind, `handleForegroundServiceStartNotAllowed()` keeps actively buffering/starting playback alive instead of pausing and stopping the service, and binding from the app UI promotes the running service to foreground once visible; version code 352, no database schema change.
- Fixed voice control reliability and edge-case bugs across receiver, session, and service:
  - Aligned `play_liked` (and empty-queue `play`) with custom/newest-first liked ordering and sent a single playlist node item over Binder to avoid `TransactionTooLargeException` on large favorites libraries.
  - Updated `applyMediaItemsAndPlay` to wait for `onSetMediaItems` to apply the resolved timeline before calling `prepare()`/`play()`, preventing empty cold-start `STATE_ENDED` teardown and brief playback of paused prior tracks.
  - Added `ColdStartRestoreGuard` so delayed persisted queue/state restores never overwrite cold-start voice song requests, playback position, or volume changes, and background voice queries do not trigger launch auto-play; `now_playing`/`next`/`previous`/`like`/`unlike` now also wait for cold-start queue restoration.
  - Replaced fire-and-forget `toggleLike` in voice `like`/`unlike` with a synchronous `SET_LIKED` custom session command keyed by `mediaId`, preventing false positives, track-change races, and podcast episode mismatches, and fixed a background cold-start crash where auto-download on like started `ExoDownloadService` and triggered `ForegroundServiceStartNotAllowedException`.
  - Fixed `cleanVoiceArtistQuery` double-stripping artist names ending in `歌` (e.g. `胡歌的歌`), kept multi-song matched `play_artist` queues instead of replacing them with mixed-artist radio, moved online song DB inserts onto `Dispatchers.IO` in a single transaction, released timed-out `MediaController` futures, unified spoken `"title - artist"` formatting and bilingual repeat mode names, added full-width `％` / Simplified `静音` volume parsing, and updated voice control docs to reflect `Allow external favorite edits` defaulting to ON.
- Fixed background music occasionally getting stuck at ducked volume or double-ducked on Android 10 head units (e.g., UIS7862/FYT) when overlapping navigation and speed-camera voice prompts drop `AUDIOFOCUS_GAIN`:
  - Distinguished `hasFullAudioFocus` and `isDucked` in `PlaybackAudioFocusState` so manual play/skip actions and returning to the foreground while playing actively re-request `AUDIOFOCUS_GAIN` to restore full volume, while automatic track transitions respect a 15-second grace period to avoid interrupting active navigation prompts.
  - Added an 18-second cancellable duck watchdog that automatically re-requests `AUDIOFOCUS_GAIN` when playback remains stuck in `DUCKED`, enabled `setWillPauseWhenDucked(true)` on `AudioFocusRequest` so Android 8+ framework `VolumeShaper` ducking does not stack onto explicit 0.2x software ducking, and added concise `Timber` diagnostics for focus state transitions and effective volume.

## 13.8.25

### 中文

- 在「設定 → 播放與音訊」其他區塊新增「**開機時自動播放**」開關（`AutoPlayOnBootKey`，預設關閉，與「開啟 App 時自動播放」分開）；啟用且同時開啟「保留播放佇列」時，裝置開機完成（支援 `BOOT_COMPLETED` 與常見車機快啟廣播 `QUICKBOOT_POWERON`）後會在背景啟動播放服務、等待登入 Cookie／代理設定就緒並還原上次的播放佇列自動續播（不開啟 App 畫面）。
- 強化開機自動播放防護：重複開機廣播自動去重、使用者已先開啟 App 或手動暫停時不會被遲到的開機廣播覆蓋、佇列無可播內容時會自動結束空轉的前景服務與通知，且鬧鐘排程例外與開機自動播放彼此隔離；無法由開機廣播啟動前景服務的 Android 版本會自動略過，不影響其他功能；STR 休眠喚醒在 Android 上沒有適用所有車機的統一標準廣播，未必會觸發；版本 code 351，無資料庫 schema 變更。

### English

- Added an **"Auto-play on boot"** toggle (`AutoPlayOnBootKey`, off by default, separate from "Auto-play on app launch") under Settings → Player & Audio → Misc; when enabled alongside Persistent queue, the device finishing booting (`BOOT_COMPLETED` as well as common head-unit `QUICKBOOT_POWERON` broadcasts) starts the playback service in the background, waits for initial YouTube auth/proxy settings to load, restores the last queue, and resumes playback automatically without opening the app UI.
- Hardened boot auto-play handling: deduplicates multiple boot broadcasts, skips delayed boot triggers if the user already opened the app or paused playback, stops the idle foreground service when no restored queue is playable, and isolates alarm rescheduling errors from boot auto-play. On Android versions that deny foreground services from boot receivers, it skips silently. STR suspend-to-RAM wake-up has no universal Android broadcast across head units, so it may not trigger on every device; version code 351, no database schema change.

## 13.8.24

### 中文

- 移除「**僅顯示有影片音樂**」過濾功能（含手機「設定 → 內容」開關、TV 首頁開關，以及首頁、搜尋、TV 收藏／歌單、相框手機點歌與播放／電台佇列的過濾邏輯），避免過濾掉過多歌曲；**完整保留**相框 KTV（含手機／車機版、相框 KTV 2 與 TV 版）的 MV 影片播放與解析度切換功能。
- 將手機／車機版相框 KTV 工具列的 MV 解析度文字大小還原為 1 倍比例（與全螢幕 MV KTV 及 TV 相框一致），避免解析度文字過大；版本 code 350，無資料庫 schema 變更。
- 在「設定 → 播放與音訊」其他區塊新增「**開啟 App 時自動播放**」開關（`AutoPlayOnLaunchKey`，預設關閉）；啟用且同時開啟「保留播放佇列」時，App 啟動還原上次的播放佇列後會自動開始播放。

### English

- Removed the **"Only show music with video"** filter feature (including the Settings → Content toggle, Android TV Home toggle, and all associated filtering across Home, Search, TV Library/Playlists, Photo Frame QR song requests, and playback/radio queues) to avoid filtering out too many tracks, while keeping Photo Frame KTV MV video playback and resolution switching intact across mobile/head-unit, Photo Frame KTV 2, and Android TV.
- Restored the mobile/head-unit Photo Frame KTV MV resolution text size from 2× back to 1× to match Fullscreen MV KTV and TV Photo Frame proportions; version code 350, no database schema change.
- Added an **"Auto-play on app launch"** toggle (`AutoPlayOnLaunchKey`, off by default) under Settings → Player & Audio → Misc; when enabled alongside Persistent queue, the restored queue begins playing automatically on app launch.

## 13.8.23

### 中文

- 調整相框 KTV「更換歌詞來源」視窗內的歌詞切換按鈕（含 Android TV 版、手機／車機版相框 KTV、相框 KTV 2 與全螢幕 MV KTV）：
  - 改為單向「關閉歌詞」按鈕，按下後立即關閉相框 KTV 設定中的「顯示歌詞」開關（全螢幕 MV KTV 則關閉該頁歌詞）並直接關閉選擇視窗，不再於視窗內切換為「顯示歌詞」按鈕。
  - 按鈕位置與 TV 預設焦點維持不變；歌詞關閉後工具列歌詞圖示仍常駐顯示，點擊即可重新開啟歌詞；版本 code 349，無資料庫 schema 變更。

### English

- Refined the lyrics action inside the Photo Frame KTV "Switch lyrics source" picker dialog (covering Android TV Photo Frame KTV, mobile/head-unit Photo Frame KTV, Photo Frame KTV 2, and Fullscreen MV KTV):
  - Replaced the two-way Show/Hide lyrics toggle with a one-way "Hide lyrics" button that immediately turns off the persisted Photo Frame "Show lyrics" setting (or the local lyrics state on Fullscreen MV KTV) and closes the picker dialog directly, instead of switching into a "Show lyrics" button inside the picker.
  - Kept the button placement and default TV D-pad focus unchanged; after lyrics are hidden, the toolbar lyrics icon remains visible and tapping it turns lyrics back on; version code 349, no database schema change.

## 13.8.22

### 中文

- 新增 **相框 KTV（含 Android TV 版、手機／車機版相框 KTV 與相框 KTV 2）「照片輪播／MV 播放」切換與畫質調整**：
  - 於控制列「人聲減弱」按鈕旁新增模式切換按鈕（預設為「照片輪播」），按下可切換為「MV 播放」（使用硬體疊層 `SurfaceView` 全螢幕播放 MV，疊加既有同步／逐字歌詞、歌詞偏移、人聲減弱與進度條；播放無 MV 的純音訊曲目時自動顯示專輯封面，切回「照片輪播」或離開相框 KTV 即自動停用視訊解碼且不中斷音樂播放）。
  - 在 MV 播放模式下，控制列旁會顯示精簡高度的畫質切換按鈕（與既有 MV 畫質設定共用並記憶），按鈕直接顯示目前實際播放的解析度（不再附加括號備註），且畫質選單僅列出該部影片實際提供的解析度項目（若影片沒有 `720p` 或 `1080p` 即不顯示該選項），切換後即時重載生效。
- 新增 **「僅顯示有影片音樂」共用設定開關**（預設關閉；位於 **TV 主頁頂部** 與 **手機設定 → 內容**）：
  - 與「隱藏有影片的音樂」互斥連動；開啟後，TV／手機首頁（含本機快速選曲與線上推薦翻頁／排行榜備援）、TV／手機搜尋（含搜尋建議、本機搜尋與相框 KTV 手機 QR 點歌，關閉後自動恢復原本搜尋篩選，且線上搜尋過濾翻頁遇到連續空頁或失敗時會自動停止載入並清除載入動畫）、TV 收藏喜愛歌曲、TV 歌單詳情（標題歌曲數同步反映過濾結果），以及點播後產生的**播放佇列與自動續播電台**皆只顯示、搜尋並續播**官方 MV**（`MUSIC_VIDEO_TYPE_OMV`，排除使用者自行上傳影片；點播純音訊曲目時仍保留使用者點選該曲，僅過濾其餘佇列項目）。
  - 補齊 `HomePage` 與 `LibraryPage` 項目解析中的 `musicVideoType` 欄位與 `Song.toSongItem()` 影片標記（共用 `MUSIC_VIDEO_TYPE_OMV` 常數），並讓 `MusicService` 以 token 計數管理相框 MV 模式、改用記憶體快取加非同步查詢避免主執行緒同步讀庫，且僅在 MV 播放啟用、連網且曲目類型未知時查驗 `videoDetails.musicVideoType`（失敗設 5 分鐘冷卻），確保舊資料誤標 MV 能正確回填升級又不增加純音訊與離線播放的額外請求；版本 code 348，無資料庫 schema 變更。
- 調整相框 KTV 工具列圖示與畫質顯示樣式（含 TV 版與手機／車機版）：
  - 移除 MV 模式與人聲減弱按鈕在開啟時的圓形背景底色，啟用時統一以純白色圖示呈現（TV 版保留遙控器焦點白框）。
  - 移除 MV 解析度按鈕的半透明外框與底色（TV 版保留焦點白框），並將手機／車機版解析度文字放大一倍以與工具列圖示比例協調。
- 新增 **相框 KTV「更換歌詞來源」視窗內的「關閉歌詞／顯示歌詞」切換按鈕**（含 Android TV 版、手機／車機版相框 KTV、相框 KTV 2 與全螢幕 MV KTV）：
  - 置於「調整搜尋關鍵字」按鈕右側（預設 TV 焦點仍維持在「調整搜尋關鍵字」按鈕），窄螢幕下自動換行排列維持版面整齊。
  - 切換時即時連動並寫入相框 KTV 設定中的「顯示歌詞」開關（全螢幕 MV KTV 則連動該頁歌詞開關）。
  - 工具列上的歌詞圖示按鈕改為常駐顯示（不因關閉歌詞而隱藏）；歌詞關閉時按下會立即重新開啟歌詞並連動寫入設定，開啟狀態下按下則維持開啟「更換歌詞來源」視窗（歌詞偏移 ±50ms 按鈕仍僅於顯示歌詞時出現）。

### English

- Added **Photo Slideshow / MV Playback toggle and resolution switcher across Photo Frame KTV (Android TV, mobile Photo Frame KTV, and Photo Frame KTV 2)**:
  - Added a mode toggle icon next to Vocal Reduction in the frame toolbar (defaulting to Photo Slideshow) to switch into fullscreen MV Playback (hardware-composited `SurfaceView` with existing synced/word-level lyrics, lyrics offset, vocal reduction, and seek bar; audio-only tracks fall back smoothly to album cover art, and switching back to Photo Slideshow or leaving the frame immediately disables video decoding without interrupting audio).
  - While in MV playback mode, a compact resolution control (persisted via the shared `MusicVideoQualityKey` preference) displays the active resolution directly (without redundant parenthesized fallback text) and opens a picker listing only the resolution tiers actually available for the current video (omitting `720p`/`1080p` when the source does not provide them), immediately reloading on change.
- Added a shared **"Only show music with video"** toggle (`VideoSongsOnlyKey`, off by default) at the top of **Android TV Home** and under **Settings → Content** on phone/head unit:
  - Mutually exclusive with "Hide video songs"; when enabled, Home (local Quick Picks and online sections with continuation/charts lookup), Search (forcing `FILTER_VIDEO`, restoring the previous filter when disabled, stopping filtered pagination cleanly on empty/failed continuation pages, plus search suggestions, local search, and Photo Frame QR song requests), TV Library Liked Songs, TV Playlist Detail (with header counts matching filtered tracks), and generated **playback / auto-radio queues** restrict online results and upcoming tracks to **official MVs** (`MUSIC_VIDEO_TYPE_OMV`, excluding user-uploaded videos) while always preserving the user's explicitly tapped song.
  - Fixed `HomePage` and `LibraryPage` item parsing and `Song.toSongItem()` to preserve `musicVideoType` (sharing `MUSIC_VIDEO_TYPE_OMV`), switched Photo Frame MV mode to token-based ref counting, removed main-thread blocking DB reads in favor of cached/async video status checks, and scoped `MusicService.recoverSong()` metadata backfill lookups to online MV-enabled playback with unknown track types plus a 5-minute failure cooldown; version code 348, no database schema change.
- Refined Photo Frame KTV toolbar button and resolution indicator styling (both TV and mobile/head unit):
  - Removed the circular active background fill from the MV mode and vocal reduction buttons, rendering active icons in solid white (keeping the white focus ring on TV for D-pad navigation).
  - Removed the translucent background and border from the MV resolution control (keeping the white focus ring on TV) and doubled the mobile/head-unit resolution font size to match toolbar icon scale.
- Added a **Show lyrics / Hide lyrics toggle button** inside the Photo Frame KTV "Switch lyrics source" picker dialog (covering Android TV Photo Frame KTV, mobile/head-unit Photo Frame KTV, Photo Frame KTV 2, and Fullscreen MV KTV):
  - Placed to the right of the "Adjust search keywords" button while keeping default TV D-pad focus on "Adjust search keywords", with a responsive wrap layout on narrow portrait screens.
  - Toggling immediately updates the persisted Photo Frame "Show lyrics" setting (and the local lyrics state on Fullscreen MV KTV).
  - Kept the toolbar lyrics icon button permanently visible even when lyrics are turned off; tapping it while lyrics are off immediately turns lyrics back on (updating the persisted setting), while tapping it when lyrics are on continues to open the lyrics source picker (`±50ms` offset buttons remain visible only while lyrics are shown).

## 13.8.21

### 中文

- 修復 MV 播放（特別是 720p／1080p 與全螢幕 MV KTV）播到中段突然卡死、必須切換全螢幕／非全螢幕才能繼續播放的問題：
  - 修正自適應視訊串流（`createVideoDataSourceFactory`）將未經 `CacheDataSource` 的 `DataSpec` 強制截斷為 `512 KB`（`CHUNK_LENGTH`）的問題：該截斷會導致 `FragmentedMp4Extractor` 每讀 512 KB 就在影格中間觸發 `EOFException`、強制進入 1 秒錯誤退避（頻寬被鎖死在 ~500 KB/s）且繞過 `DefaultLoadControl` 持續超載視訊緩衝。移除多餘的 `subrange` 截斷後，視訊得以單一連續串流全速載入並正確受 `DefaultLoadControl` 節流。
  - 修正 Media3 1.10 將無 URL scheme 的 `MediaItem`（僅含影片 ID）誤判為本地檔案而把視訊緩衝上限縮減至 18.75 MiB，導致 `MergingMediaSource` 在視訊軌吃滿緩衝時餓死音訊軌並陷入 `DefaultLoadControl` 死鎖與 `BUFFERING ↔ READY` 震盪的問題；改為明確設定 `48 MiB` 目標緩衝、`15s` 最低時間緩衝優先（`prioritizeTimeOverSizeThresholds = true`）與 `50s` 上限，兼顧防死鎖與車機記憶體控制；此設定只在播放 MV 影片時生效，純音樂播放仍維持原本約 `50s` 的預先緩衝，避免在隧道或訊號差的地方斷音。
  - 修正進出全螢幕 MV KTV 時因 `LaunchedEffect` 與 `DisposableEffect.onDispose` 時序差造成 `videoRenderTokens` 瞬間歸零、強制重建 `MediaCodec` 並清空所有已緩衝視訊的問題：改以 `DisposableEffect` 同步管理 token，並於 `MusicService` 加入 `350ms` 釋放防抖，讓全螢幕與非全螢幕切換可無縫延續原有解碼器與緩衝進度；版本 code 347，無資料庫 schema 變更。

### English

- Fixed MV playback (especially at 720p/1080p and in Fullscreen MV KTV) freezing mid-song until toggling between fullscreen and non-fullscreen:
  - Fixed `createVideoDataSourceFactory()` artificially truncating every non-cached video `DataSpec` to `512 KB` (`CHUNK_LENGTH`), which caused `FragmentedMp4Extractor` to throw `EOFException` mid-sample on every 512 KB boundary, stall for 1 second per chunk on ExoPlayer's error-retry backoff (capping throughput at ~500 KB/s), and bypass `DefaultLoadControl`'s 1 MB check interval so video buffered unchecked past memory limits. Removing the artificial `subrange` allows continuous streaming at full bandwidth under normal `DefaultLoadControl` pacing.
  - Fixed a `DefaultLoadControl` buffer deadlock in `MergingMediaSource` where Media3 1.10 misclassified schemeless video-ID `MediaItem` URIs as local playback and shrank the video buffer budget to 18.75 MiB, allowing a fast video track to exhaust the allocator, starve the audio track at chunk boundaries, and thrash `STATE_BUFFERING ↔ STATE_READY`; configured `createMusicCabinLoadControl()` with an explicit 48 MiB target, `15s` minimum / `50s` maximum buffer durations, and `prioritizeTimeOverSizeThresholds = true` so lagging tracks can never deadlock while RAM stays bounded on car head units. These thresholds apply only while a video track is selected; audio-only playback keeps its previous `50s` read-ahead buffer for tunnels and weak-signal areas.
  - Fixed the render-token handoff gap when entering or exiting Fullscreen MV KTV (where `DisposableEffect.onDispose` released the outgoing token before the incoming screen's `LaunchedEffect` acquired its token, tearing down `MediaCodec` and wiping the video buffer on every toggle) by switching both `Thumbnail` and `MvKtvScreen` to synchronous `DisposableEffect` token ownership and adding a `350ms` release debounce in `MusicService`; version code 347, no database schema change.

## 13.8.20

### 中文

- 修復 YouTube 停止提供單一影音合併檔（`itag 18`）導致 MV 影片無法播放的問題，改為使用 Media3 原生 `MergingMediaSource` 零轉碼即時同步合併「視訊分離軌」與「音訊分離軌」：
  - 改以 `VISIONOS` 為主力搭配既有 `WEB_REMIX`／`TVHTML5`（含 Cipher 與 PoToken）解析分離串流，並以尾段 Byte-Range 驗證排除中後段 403 網址，同一次 `/player` 請求同時取得音畫串流，保留原有高音質、EQ、響度正規化、KTV 人聲消除與離線音訊快取。
  - 針對車機（如 UIS7862）效能最佳化：嚴格優先選擇 H.264（`avc1`）硬體解碼與 30fps（避開 AV1 軟體解碼）、視訊軌不佔用音樂快取與不預載大檔、Crossfade 副播放器停用視訊軌避免雙硬解衝突。
  - 新增 **MV 畫質選擇（480p / 720p / 1080p）**：預設 `480p`（兼顧行動網路流暢度），使用者於「設定 → 播放與音訊」或全螢幕內調整後會記憶設定，後續所有 MV 自動套用該畫質並即時重載生效。
- 新增 **MV 全螢幕按鈕與全螢幕 MV KTV 模式**：
  - 播放頁 MV 畫面左上角新增「全螢幕」按鈕，點擊即可進入全螢幕沉浸式 MV KTV（採 `SurfaceView` 硬體疊層直出、維持螢幕恆亮、切回時無縫保留播放頁狀態）。
  - 全螢幕 MV KTV 整合與相框 KTV 一致的體驗：底部疊加同步／逐字 KTV 歌詞、可拖曳進度條（含即時歌詞預覽），上方控制列提供時鐘、曲目資訊、上一首／播放暫停／下一首、歌詞開關（支援中英文多語言）、**歌詞更換**（搜尋所有歌詞來源並重置偏移）、歌詞偏移 `±50ms`、**KTV 人聲消除（原唱／伴奏）**、畫質快速切換（480p／720p／1080p）與退出全螢幕；播放中閒置 5 秒自動隱藏控制列，播放到純音訊歌曲時平滑切換為專輯封面背景。
- 抽取並共用 **「中文歌詞簡轉繁」** 設定（預設開啟）：將原先相框 KTV 的簡轉繁開關統一至 DataStore 單一設定鍵（`LyricsS2tEnabledKey`），於「設定 → 內容 → 歌詞」中新增「中文歌詞簡轉繁」開關，與相框 KTV 設定面板雙向連動，並同時套用於相框 KTV 與全螢幕 MV 歌詞；版本 code 346，無資料庫 schema 變更。

### English

- Fixed broken MV video playback caused by YouTube removing single-file muxed formats (`itag 18`) by switching to zero-transcode real-time adaptive stream merging via Media3 `MergingMediaSource`:
  - Resolves separate adaptive video and audio tracks through `VISIONOS` with `WEB_REMIX` / `TVHTML5` (cipher + PoToken) fallback and tail byte-range validation to reject mid-stream 403 URLs, sharing a single `/player` request while keeping full audio quality, EQ, loudness normalization, vocal reduction, and offline audio caching intact.
  - Tuned for low-power car head units (such as Unisoc UIS7862): strictly prioritizes H.264 (`avc1`) hardware decoding and `<= 30fps` over VP9/AV1, streams video directly without evicting `playerCache` audio or prefetching large video files, and keeps video disabled on the crossfade secondary player to prevent dual hardware decoder contention.
  - Added persistent **MV video quality selection (`480p` / `720p` / `1080p`)**, defaulting to `480p` for mobile networks; once changed in Settings → Playback and audio or inside fullscreen MV KTV, all subsequent MVs remember and apply the selected resolution immediately.
- Added a **Fullscreen button** on the MV video and a **Fullscreen MV KTV mode**:
  - Tapping the fullscreen button on the player MV opens an immersive fullscreen MV KTV screen (`SurfaceView` hardware composition, keep-screen-on, seamless render-token handoff without black flash).
  - Reuses the Photo Frame KTV overlay system over live MV video: bottom synced/word-level KTV lyrics, interactive bottom seek bar with live lyrics scrub preview, and an auto-hiding (5s idle while playing) top bar with clock, song info, playback controls, localized lyrics on/off toggle, lyrics source picker (`FrameLyricsSourcePicker`), `±50ms` lyrics offset, KTV vocal reduction toggle, quick 480p/720p/1080p quality selector, and exit fullscreen; audio-only tracks in the queue smoothly display album cover art instead of leaving fullscreen.
- Unified **Convert Chinese lyrics to Traditional (S2T)** into a single shared DataStore preference (`LyricsS2tEnabledKey`, default ON): added the toggle under Settings → Content → Lyrics and wired all Photo Frame KTV settings panels and `FrameLyricsOverlay` to the same source of truth so Photo Frame KTV and Fullscreen MV KTV stay synchronized without duplicated code; version code 346, no database schema change.

## 13.8.19

### 中文

- 修正「預設內容語言」為系統預設時，繁體／簡體中文裝置（Android 回報 `zh-Hant-TW`、`zh-Hant-HK`、`zh-Hans-CN` 等帶字體碼語系）因無法比對 `LanguageCodeToName` 而錯誤退回英文 `"en"`，導致 YouTube Music 歌名與歌手名稱顯示為英文譯名或羅馬拼音（例如 `Soft Hearted` / `Ricky Hsiao`）的問題：
  - 新增 `YouTubeLocaleResolver` 統一處理啟動初始化與設定監聽的系統語系正規化（正確對應 `zh-TW`、`zh-HK`、`zh-CN` 與 `he`/`in` 等語系），並同步修正酷狗歌詞繁體開關（`KuGou.useTraditionalChinese`）與 InnerTube HTTP `Accept-Language` 標頭。
  - 修正本地資料庫與同步流程（播放回復、插入歌曲、專輯更新、喜愛／收藏／歌單同步與手動「重新抓取」）：在保留使用者自訂歌手別名（`ArtistNameAliases`）與手動中文標題編輯的前提下，自動以最新的本地化 YouTube 歌手與歌名更新先前在 `"en"` 狀態下快取的英文／羅馬拼音名稱，且手動「重新抓取」會即時同步更新目前播放佇列顯示；版本 code 345，無資料庫 schema 變更。

### English

- Fixed Chinese-locale devices (`zh-Hant-TW`, `zh-Hant-HK`, `zh-Hans-CN`, etc.) falling back to `"en"` whenever Default content language was set to System default, which caused YouTube Music track titles and artist names to appear as English translations or romanizations (e.g., `Soft Hearted` / `Ricky Hsiao`) while Video Details showed Chinese:
  - Added `YouTubeLocaleResolver` to normalize script-qualified Android locales (`zh-Hant-TW` → `zh-TW`, `zh-Hant-HK`/`zh-Hant-MO` → `zh-HK`, `zh-Hans-CN` → `zh-CN`, plus legacy ISO codes) consistently across startup and settings observation, fixed `KuGou.useTraditionalChinese`, and aligned the InnerTube `Accept-Language` HTTP header with `locale.hl`.
  - Updated local Room metadata writes, library/liked/playlist sync, and manual Refetch so previously cached English/romanized YouTube artist names and stale Latin-fallback song titles refresh cleanly to localized names without overwriting user `ArtistNameAliases`, local artists, or manual localized title edits, and immediately reflect in the active player queue on Refetch; version code 345, no database schema change.

## 13.8.18

### 中文

- 修正 Android TV 相框 KTV 控制列下方提示：將歌詞偏移「−」與「＋」按鈕取得焦點時顯示的英文說明，補上繁體中文對映（「減少歌詞偏移」與「增加歌詞偏移」），與其他 TV 介面提示一致。
- 修正播放頁封面與音樂錄影帶（MV）顯示的多項穩定性與介面問題：
  - `VideoSurface` 重新進入畫面時立即同步目前的 `player.videoSize`，修正收合播放器、切看歌詞或旋轉螢幕後 4:3／直式 MV 被重置回 16:9 變形的問題；並在 Crossfade 切換或重建播放器時透過 `playerFlow` 重新綁定 `Surface`，避免黑屏。
  - 監聽視訊軌選擇狀態，當串流因 403 降級為純音訊時立即隱藏黑底露回專輯封面；並於切換為純聲音、收合播放器、顯示歌詞或進入背景時停用 ExoPlayer 視訊軌解碼，降低耗電與發熱，播放 MV 畫面期間則自動維持螢幕恆亮。
  - 修正 MV 快取鍵（`#video`）與下一首預載（Prefetch）未對齊導致重複走網路與重複預載的問題；修正播放清單含連續重複曲目時封面輪播因重複 key 閃退，並改以響應式佇列／隨機狀態更新輪播。
  - 優化橫向車機／平板版面與視覺細節：補齊左側內距、取消過大的純黑 letterbox 邊框改以圓角貼合影片或封面實際比例、新增影片「等比完整／滿版填滿」切換按鈕並強化左上角控制鈕對比與 44dp 觸控面積、修正淺色主題下 Cast 按鈕與隱藏封面／Android TV 狀態不一致，以及在 Android 11（API < 31）為模糊背景補上漸層色回退避免低解析度馬賽克；版本 code 344，無資料庫 schema 變更。

### English

- Fixed the Android TV Photo Frame KTV control hint showing English for the lyrics offset − and + buttons: both focus labels now have Traditional Chinese mappings ("減少歌詞偏移" and "增加歌詞偏移"), matching the rest of the TV interface.
- Fixed player cover artwork and music video (MV) playback stability, caching, and UI issues:
  - Seeded `VideoSurface` aspect ratio from the active `player.videoSize` on re-entry so 4:3 or vertical MVs no longer stretch back to 16:9 after collapsing the player, toggling lyrics, or rotating; subscribed to `service.playerFlow` and preserved TextureView `Surface` ownership so crossfade swaps and player recreations rebind cleanly without black screens.
  - Tracked active video track selection so 403 audio-only fallbacks immediately uncover the album art, disabled ExoPlayer video track decoding whenever the video surface is hidden, in lyrics/collapsed sheet, or backgrounded to save battery, and enabled `keepScreenOn` on the video surface while playing.
  - Aligned `#video` cache lookups in `createDataSourceFactory` and `prefetchTrackStart` so cached MV bytes avoid redundant network lookups and repeated prefetches; disambiguated thumbnail carousel keys with timeline window indices to prevent duplicate-key crashes on consecutive identical songs and switched carousel inputs to reactive queue/shuffle flows.
  - Polished landscape head-unit/tablet layout and visual contrast: added balanced left padding, hugged the rounded frame to the actual video/cover aspect ratio instead of filling oversized black or grey bars, added a Fit/Fill video toggle beside a larger 44dp high-contrast overlay toggle, fixed light-theme Cast icon contrast and `hidePlayerThumbnail`/Android TV guards, and added a palette-gradient fallback for `PlayerBackgroundStyle.BLUR` on Android 11 and below (API < 31); version code 344, no database schema change.

## 13.8.17

### 中文

- 修正 Android TV 版「播放佇列（Queue）」無法加入喜愛歌曲的問題：播放佇列中的每一首歌曲（含目前正在播放的曲目）皆補上愛心（喜愛／取消喜愛）與加入歌單按鈕，與搜尋、收藏、歌單詳情頁一致，並在底部播放列新增目前播放歌曲的愛心快捷按鈕。
- TV 版歌曲列（包含播放佇列、搜尋、收藏與歌單詳情）新增長按支援（遙控器長按 OK／Enter 或觸控長按），長按即可直接切換喜愛狀態並顯示即時提示，不再需要猜測或跳離目前頁面；播放佇列在目前歌曲已於畫面內時也不再強制重捲造成焦點偏移。
- TV 版「收藏 → 喜愛歌曲」改為依加入喜愛時間由新到舊排序（與手機版一致），剛加入喜愛的歌曲會立即顯示在清單最上方。
- 精簡 Android TV 版頂部標題與左側導覽列版面：縮小「MusicCabin」與各頁面標題字級與上下留白，緊縮左側選單項目的高度與間距以一次顯示更多選項；將「停止並退出」改為固定在最上方（首頁上方），並將「相框 KTV」移至首頁正下方。
- 最佳化相框 KTV（含 TV 版、手機／車機版與相框 KTV 2 本機及 Google Drive 雲端）首次開啟與多照片（200+ 張）載入效能：移除主執行緒對所有照片逐一執行 `File.canonicalFile` 的同步磁碟 I/O（含 TV 設定頁缺漏的 `remember`），將 `PhotoCatalog` 與 `LocalPhotoCatalog` 改為先發佈已存索引、以批次 SQL 一次驗證 MediaStore 照片並在釋放鎖與不阻塞 `busy` 狀態下併發完成背景檢查（同時修正 `LocalPhotoFrameViewModel.clearReceived()` 逐張重寫 DataStore），讓 `DriveImageCache` 全量掃描／建立索引時不再鎖住 `indexAccess` 阻塞前景快取讀取且跳過已索引項目，並將 OpenCC 歌詞簡轉繁移至背景執行緒，解決低階 Android TV 首次開啟相框 KTV 卡頓十餘秒無法移動選單的問題；版本 code 343，無資料庫 schema 變更。

### English

- Fixed Android TV Queue rows having no way to like songs: every queued track (including the currently playing track) now exposes D-pad-accessible Like (heart) and Add-to-playlist buttons matching Search, Library, and Playlist detail screens, and the bottom Now Playing bar also adds a quick heart toggle for the active track.
- Added long-press support (TV remote OK/Enter hold and touch/pointer long-press) across TV song rows (Queue, Search, Library, and Playlist detail) to toggle liked status directly with an immediate confirmation toast, and stopped auto-scrolling the Queue list when the active item is already visible so D-pad focus stays anchored.
- Changed TV Library → Liked songs to sort newest-first (matching the mobile default) so newly liked tracks appear immediately at the top of the list.
- Refined the Android TV top header and sidebar layout: tightened the `MusicCabin` and page title sizing and vertical padding, made sidebar navigation items more compact so more options fit at once, pinned "Stop and exit" at the top above Home instead of at the bottom, and moved "Photo frame KTV" directly below Home.
- Eliminated the 15–20s first-open freeze and multi-photo (200+) startup stalls across TV Photo Frame KTV, mobile Photo Frame KTV, and Photo Frame KTV 2 (both local and Google Drive): replaced per-photo main-thread `File.canonicalFile` syscalls in `isImportedUri` with cached in-memory path normalization (plus missing `remember` in TV settings), batched MediaStore photo validation into single collection queries and released catalog mutex/`busy` locks during background validation in both `PhotoCatalog` and `LocalPhotoCatalog` (plus batch `removeSources` for `LocalPhotoFrameViewModel.clearReceived()`), stopped `DriveImageCache` background scans/indexing from holding `indexAccess` across disk validation or re-validating already-indexed entries, stabilized the TV slideshow session across bounds backfill, and moved OpenCC Simplified-to-Traditional lyrics conversion off the main thread; version code 343, no database schema change.

## 13.8.16

### 中文

- 恢復相框 KTV（FOSS 相框 KTV、GMS 相框 KTV 2 與 Android TV 相框 KTV）原本的緊湊控制列按鈕與行距配置：按鈕基準恢復為 40dp、圖示 32dp、水平間距 3dp、列距 2.5dp（並取消 1x 下 Material 48dp 強制撐大），移除控制列中佔用寬度與製造大間距的分組分隔線，同時將頂部控制區外距恢復為 4dp 基準（含 TV 版），避免在車機或 TV 開啟自動縮放上限 3x 時按鈕間距過大、折行壓到歌詞。
- 恢復底部歌詞區上下內距為 6dp 基準，並將進度條展開時的歌詞底部避讓倍率上限對齊進度條實際縮放上限（1.5x），避免 3x 縮放時歌詞與進度條之間出現過大空白；版本 code 342，無資料庫 schema 變更。

### English

- Restored the pre-13.8.14 compact control-bar sizing and spacing across all Photo Frame KTV screens (FOSS Photo Frame KTV, GMS Photo Frame KTV 2, and Android TV Photo Frame KTV): 40dp buttons with 32dp icons (without the forced 48dp floor at 1x), 3dp horizontal icon gap, 2.5dp row spacing, no width-consuming dividers in the control strip, and 4dp baseline top overlay padding (including on TV) so 1x stays tight and 3x on car head units/TV no longer explodes spacing or wraps onto the lyrics.
- Restored the compact 6dp baseline vertical padding on the bottom lyrics overlay and capped the progress-bar lyrics clearance scale at 1.5x to match the bar's own visual scale cap, eliminating excessive blank gap above the seek bar at 3x; version code 342, no database schema change.

## 13.8.15

### 中文

- 相框 KTV（FOSS 相框 KTV、GMS 相框 KTV 2 與 Android TV 相框 KTV）畫面最下方新增播放進度條：控制列顯示時可拖動（或點按）跳轉至任意播放位置，控制列隱藏時則自動縮成極細純顯示進度線，不干擾照片與歌詞觀賞。
- 拖動進度條或以 TV 遙控器調整進度時，底部 KTV 歌詞會即時同步預覽目標時間點的對應歌詞與逐字位置，方便快速拉回想重唱的段落；進度條展開時會自動將歌詞平滑上移避開重疊，並於一起聽訪客模式下維持只讀顯示。
- TV 相框底部進度條支援遙控器焦點切換（方向鍵下進入進度條、左右鍵 5s／10s／20s 漸進快轉倒轉、OK 立即跳轉或短暫停手自動跳轉、返回取消預覽），並支援實體遙控器快轉／倒轉鍵與滑鼠／飛鼠拖曳；版本 code 341，無資料庫 schema 變更。

### English

- Added a bottom playback progress bar across all three Photo Frame KTV screens (FOSS Photo Frame KTV, GMS Photo Frame KTV 2, and Android TV Photo Frame KTV): displays an interactive seek bar with timestamps while controls are visible, and collapses to an ultra-thin read-only progress line when controls are hidden.
- Scrubbing the progress bar live-previews the KTV lyrics (including word-level progress) at the target timestamp so singers can locate any chorus or verse before releasing; lyrics automatically lift smoothly above the bar to prevent overlap, and Listen Together guests remain read-only.
- Added full Android TV remote support to the bottom seek bar (D-pad Down to focus, Left/Right with 5s/10s/20s hold acceleration, OK to jump immediately or short idle auto-commit, Back to cancel preview, plus physical Fast-Forward/Rewind media keys and mouse/pointer drag); version code 341, no database schema change.

## 13.8.14

### 中文

- 修正語音點歌（含公開語音入口與 Android Auto 語音搜尋）帶歌手名點特定歌曲時（例如「梁靜茹 如果有一天」或「梁靜茹的勇氣」）常播成該歌手其他熱門歌的問題。
- 線上語音搜尋改為優先使用 YouTube Music 純歌曲篩選（`FILTER_SONG`），無結果時才退回綜合摘要搜尋；且不再把摘要中的「Top result（最佳結果）」歌曲整個濾掉，並依歌名與歌手匹配度加權排序（不論「歌手 歌名」、「歌名 歌手」或「歌手的歌名」都會優先命中目標曲目）。
- 語音入口點歌改為將已選定的歌曲直接交給播放服務建立 Radio 佇列，不再重複搜尋兩次，確保實際播放曲目與回覆歌名一致，並減少搜尋延遲；版本 code 340，無資料庫 schema 變更。
- 修復 TV 版與相框 KTV 第一批 P0 介面問題：修正 TV 相框設定「傳照片與點歌」頁網址疊在 QR Code 上方的重疊問題；TV 登入授權改為左右兩欄排版讓 1080p 畫面一屏完整顯示；TV 左側導覽列維持可上下捲動並加上捲動箭頭提示與切頁焦點保護；修正 TV 歌單載入失敗誤顯示「載入中…」與加入歌單彈窗標題誤植及高度裁切；修正 TV 相框無歌曲時初始零焦點與背景誤搶焦點。
- 修正 QR 點歌網頁點擊「插播／加到最後」後按鈕永久停用的問題，改為短暫顯示成功狀態並加入底部浮動提示（不再被 10 秒輪詢覆蓋），同時為「移除」套用危險色標示。
- 改善相框 KTV 2 的 Google Drive 體驗：移除多餘的無標籤啟用開關，改為直接點擊「連接 Google Drive」一步連線；瀏覽資料夾時按「取消」只中止當次請求、不再斷開整個連線與清空輪播；關閉設定面板不再重複重拉 Drive；清除正式版文案中殘留的測試期字眼。
- 第二批 P1 UI/UX 全面升級：共用相框控制列加大至 48dp 觸控區與 8dp 間距、加上功能分隔線／返回鍵／歌詞時間偏移即時提示，底部歌詞強化三段漸層、陰影與亮底可讀性，並將 100ms 進度更新隔離在單行 KTV 元件；QR Code 改至背景執行緒產生並銳利化；KTV v1 與 KTV 2 設定面板支援整列點按開關、滑桿無障礙即時寫入、KTV 2 預設收合傳圖 QR 區並統一強遮罩與清除確認文案；TV 版補齊深色色票與 10-foot 字體（≥14sp／正文 16–18sp）、套用 5% Overscan 安全邊距（48dp／27dp）、統一 `tvFocusRing` 圓角焦點框與 Switch 開關，並在 TV 相框按鈕聚焦時顯示中文功能標籤。
- 第三批 P2 質感與無障礙升級：TV 首頁升級為分區橫向輪播卡片列並支援可略過更新橫幅與載入／錯誤提示；TV 媒體庫改為「喜愛歌曲／收藏的歌單」雙分頁切換並消除初始載入空清單閃爍；TV 播放佇列進頁自動定位至目前曲目並新增隨機／循環／移除單曲控制；TV 底部播放列加上進度條與預設封面框；TV 離開／登出／刪除歌單統一改用安全確認彈窗（預設聚焦取消），更新日誌升至 16sp 可聚焦捲動閱讀；手機相框 v1/v2 加入控制列淡入淡出、減少動態效果（Reduced Motion）支援、開關設定不黑閃、雙圖 2dp 黑邊分隔、點網址快速複製、Drive 顯示目前播放資料夾與中斷連線確認，並優化 QR 網頁無障礙與手機端 TV 授權頁鍵盤避讓、即時驗證與狀態分色卡片。
- 強化相框 KTV 人聲減弱（Phase 1 音質與穩定性升級）：改用 3 階 Butterworth 正交分頻修正 200 Hz 左右聲道非對稱陷波／+3 dB 峰問題、切換時加入 25 ms 平滑淡入淡出與軟限幅消除爆音、單聲道自動略過處理；啟用人聲減弱期間自動暫停硬體 Audio Offload 與跳過靜音並調整處理鏈順序（`normalization -> silence -> vocal -> eq`）；補齊 TV 組態變更保護與滑掉背景工作自動結束人聲減弱；相框控制列在設定按鈕左側新增「原唱／伴唱」一鍵快捷按鈕（手機版移除 X 離開鍵並還原單擊畫面任意處隱藏／顯示歌名、時鐘與控制列，包含未選照片顯示專輯封面時），同時統一 TV 設定開關可用狀態與加上 Chromecast 投放／單聲道提示。

### English

- Fixed voice playback (both the public voice broadcast entry and Android Auto voice search) frequently playing another popular song by the same artist instead of the requested track when the query includes an artist name (e.g. "梁靜茹 如果有一天" or "梁靜茹的勇氣").
- Online voice search now queries YouTube Music with the Songs filter (`FILTER_SONG`) first and falls back to search summaries only when empty, stops discarding `SongItem` matches from the "Top result" section, and ranks candidates by title and artist match quality regardless of word order or possessive phrasing.
- The voice receiver now hands its selected song directly to the media session to seed playback/radio instead of triggering a second YouTube search, keeping the spoken title and played track consistent while cutting latency; version code 340, no database schema change.
- Fixed the first batch of P0 UI/UX issues across TV and Photo Frame KTV: prevented the URL from overlapping the QR code in TV Photo Frame Transfer settings; switched TV Account login to a two-column layout that fits 1080p without scrolling; preserved vertical scrolling on the TV nav rail with scroll-cue chevrons and crash-safe focus restoration; fixed TV playlist load errors showing "Loading…", TV Add-to-Playlist mislabeled heading and 540dp clipping, and TV Photo Frame stranded initial focus / invisible background focus.
- Fixed the QR song-request web page permanently disabling "Play next" / "Add to end" buttons after success, adding inline confirmation, a floating bottom toast that isn't wiped by the 10s poll, and danger styling for Remove.
- Improved Photo Frame KTV 2 Google Drive UX: removed the redundant unlabeled enable switch so "Connect Google Drive" works in one step, changed Cancel while connected to abort only the in-flight request without disconnecting/clearing playback, stopped re-fetching Drive on every settings dismissal, and replaced residual test-guide wording with production copy.
- Batch 2 P1 UI/UX polish: upgraded shared Photo Frame controls to 48dp touch targets / 8dp spacing with dividers, exit button, and live lyrics-offset toast; strengthened lyrics scrim, shadow, and bright-photo contrast while isolating 100ms progress reads to the active KTV line; moved QR generation off the main thread with crisp nearest-neighbor rendering; made KTV v1/v2 settings rows full-row clickable with accessible immediate slider commits, collapsed KTV 2's QR section by default, and fixed disabled destructive button borders and clear-all copy; upgraded TV with complete dark theme tokens, 10-foot typography (14-18sp), 5% overscan safe margins (48dp/27dp), unified focus rings, Material switches in TV frame settings, and focused control labels in TV Photo Frame.
- Batch 3 P2 polish & accessibility: upgraded TV Home to horizontal Leanback carousels with a dismissible update banner and loading/error states; split TV Library into Liked Songs / Saved Playlists tabs without empty-state flash; added Queue auto-scroll, shuffle/repeat toggles, and per-track removal; added Now Playing progress bar and artwork placeholder; unified TV Exit/Logout/Delete confirmations with safe Cancel default focus and made TV Update release notes 16sp focusable/scrollable; added reduced-motion support, overlay fade transitions, no-black-flash settings pause, 2dp paired-photo divider, tap-to-copy transfer URLs, Drive active playing-folder indicator and disconnect confirmation, QR web accessibility & diffed polling, TV overscan/caching in MediaStorePhotoBrowser, and phone AuthorizeTvScreen keyboard insets, live validation, and color-coded status cards.
- Upgraded Photo Frame KTV vocal reduction (Phase 1 DSP & UX): switched to a 3rd-order quadrature Butterworth crossover (eliminating the 200 Hz L/R notch & +3 dB peak asymmetry), added a 25 ms wet/dry crossfade ramp and C1 soft clipper to remove toggle clicks/pops, and bypassed mono tracks cleanly via `BaseAudioProcessor`; automatically suspends hardware Audio Offload and Skip Silence while vocal reduction is active and reorders the audio processor chain (`normalization -> silence -> vocal -> eq`); preserved TV vocal reduction across configuration changes and ended active sessions on task removal; added an in-frame Original / Accompaniment quick toggle to the left of Settings (removing the X exit button on mobile and restoring single-tap hide/show for the clock, title, and controls including when showing album cover fallback), unlocked the TV settings switch during photo scans, and added Cast / mono availability hints.

## 13.8.13

### 中文

- 修正橫式播放器切換到封面時，封面被縮成中間一個小方塊的問題：封面原本被限制在正方形框內，和撐滿播放區的影片不一致。
- 現在橫式的封面與影片共用同一個大區域，封面維持原始比例置中，最大可填滿整個播放區；左右或上下的多餘空間自然留白，不會變形。
- 直式播放維持原本的方形封面，不受影響；版本 code 339，無資料庫 schema 變更。

### English

- Fixed the cover shrinking into a small square in the middle of the landscape player when switching away from the video: the cover was confined to a square box while the video filled the whole playback area.
- Landscape covers now use the same large area as the video, kept centered at their original aspect ratio and as large as the playback area allows, with natural letterboxing instead of distortion.
- Portrait playback keeps its square cover unchanged; version code 339, no database schema change.

## 13.8.12

### 中文

- 修正「備份後立即還原」必定失敗的問題：還原流程原本會要求播放服務關閉並等待 5 秒，但服務被介面綁定時 Android 不會銷毀它，等待逾時就中止還原。
- 現在還原改成兩階段：先在目前程序內驗證備份並放到暫存區，接著自動重新啟動；新程序啟動時、資料庫與設定載入前，才把暫存檔換上。不再需要停止播放服務，也不會再逾時。
- 若還原驗證失敗，不會留下半套資料，也不會重啟 App；下次啟動會自動丟棄不完整的暫存。
- 版本 code 338；無資料庫 schema 變更。

### English

- Fixed restore always failing right after a backup: the restore flow used to stop the playback service and wait up to 5 seconds, but Android does not destroy a bound service, so the wait timed out and the restore aborted.
- Restore is now two-phase: the backup is validated and staged in the current process, the app restarts itself, and the next process applies the staged files before the database and settings are opened. The playback service no longer needs to stop, so the timeout cannot happen.
- A failed validation leaves no partial data and does not restart the app; an incomplete staging is discarded on the next start.
- Version code 338; no database schema change.

## 13.8.11

### 中文

- 橫式播放器控制區改用緊湊間距：進度條上方與按鍵列上方的留白由 24dp 縮為 10dp，音量條上方由 12dp 縮為 8dp，內容與底部按鈕列的間距由 24dp 縮為 12dp。
- 高度較矮的車機螢幕上，右側控制內容原本就比可用空間高，導致音量條仍被裁切；縮減留白後音量條可完整顯示。
- 直式畫面的間距維持不變；版本 code 337。

### English

- The landscape player controls now use compact spacing: the gaps above the seek bar and above the play controls shrink from 24dp to 10dp, the gap above the volume slider from 12dp to 8dp, and the bottom gap to the queue bar from 24dp to 12dp.
- On short car head-unit screens the right-side controls were taller than the available space, which kept clipping the volume slider; the reduced spacing makes it fit fully.
- Portrait spacing is unchanged; version code 337.

## 13.8.10

### 中文

- 修正橫式播放器右側的音量控制條被底部按鈕列（播放佇列、隨機、歌詞、循環）蓋住的問題。
- 原因有二：右側控制區把狀態列高度重複計算了兩次，把內容往下擠；且橫式沒有像直式一樣為底部按鈕列預留空間。
- 現在上面只預留一次狀態列高度，下面比照直式保留底部按鈕列的高度，音量條會完整顯示在按鈕列上方，不需要滑動畫面。
- 版本 code 336；無資料庫 schema 變更。

### English

- Fixed the volume slider on the right side of the landscape player being covered by the bottom button row (queue, shuffle, lyrics, repeat).
- Two causes: the right-side controls counted the status bar height twice, pushing content down, and landscape did not reserve space for the collapsed queue bar like portrait does.
- The status bar height is now counted once at the top, and the collapsed queue bar height is reserved at the bottom like portrait, so the volume slider is fully visible above the button row without scrolling.
- Version code 336; no database schema change.

## 13.8.9

### 中文

- 修正橫式播放音樂錄影帶時影片比例被拉寬變形的問題：原本影片先撐滿整個顯示區、再依正方形封面框的比例壓縮，遇到手機橫式的寬扁顯示區就會左右拉寬。
- 現在改為先量測實際可用區域，再依影片本身的長寬比算出正確大小並置中，上下與左右的黑邊自然產生，任何螢幕比例都不會變形。
- 直式與純聲音模式的顯示不變；版本 code 335。

### English

- Fixed landscape music videos looking stretched horizontally: the video was first scaled to fill the whole area and then squeezed with the square-cover ratio, which distorted wide phone layouts.
- The video is now sized from the measured available area and the stream's own aspect ratio, then centered, with the leftover space letterboxed, so no screen shape distorts it.
- Portrait and audio-only layouts are unchanged; version code 335.

## 13.8.8

### 中文

- 橫式（landscape）播放時，音樂錄影帶畫面改為填滿播放器左側的整個可用空間，不再縮在正方形封面框內；16:9 影片的顯示高度約為原本的兩倍。
- 直式（portrait）播放畫面維持不變；影片仍以等比縮放、留黑邊、不裁切的方式顯示。
- 切換為純聲音、顯示影片畫面、雙擊快轉等操作位置與行為維持不變。
- 版本 code 334；無資料庫 schema 變更。

### English

- In landscape, the music video now fills the entire available space on the player's left side instead of being confined to the square cover box; a 16:9 video renders roughly twice as tall as before.
- Portrait playback is unchanged; the video is still letterboxed without cropping.
- The switch to audio only, show video, and double-tap seek controls keep their positions and behavior.
- Version code 334; no database schema change.

## 13.8.7

### 中文

- 修正「音樂錄影帶播放」在手機上全部影片不會動的問題：先前只向 YouTube 的 Android 用戶端發出單一影片請求，該請求缺少裝置欄位時會被 YouTube 以 HTTP 400 拒絕，導致所有影片都退回純音訊。
- 影片請求現在補齊 Android 用戶端的裝置資訊，並改為依序嘗試 Android、iOS、內嵌網頁三種支援影片的來源：第一個來源被拒絕時自動換下一個，直到取得影片為止。
- 被拒絕的影片來源會暫停使用兩分鐘，避免每一首歌都重複浪費請求時間；任一來源成功後立即清除標記。
- 在「串流來源」設定中停用 TVHTML5 時，影片解析也會一併跳過對應的內嵌網頁來源。
- 影片解析仍失敗時，行為與之前相同：自動退回純音訊，播放不中斷。
- 版本 code 333；無資料庫 schema 變更。

### English

- Fixed music videos never playing on phones: the previous single-client video request to YouTube's Android client was answered with HTTP 400 whenever its device context was incomplete, so every video silently fell back to audio.
- The video request now sends a complete Android client device context and tries the video-capable clients in order (Android, iOS, embedded web player): a rejected source falls through to the next one until a video stream resolves.
- Clients rejected at the request level are parked for two minutes so subsequent songs skip the wasted round trip; a successful resolution clears the mark immediately.
- When TVHTML5 is disabled in the stream source settings, the embedded web video source is skipped as well.
- When video resolution still fails, behavior is unchanged: playback falls back to audio without interrupting the song.
- Version code 333; no database schema change.

## 13.8.6

### 中文

- 新增「音樂錄影帶播放」設定（預設關閉）：開啟後，帶有 YouTube 影片的歌曲會在手機播放頁顯示影片畫面，畫質 360p，需要網路。影片以完整畫面等比顯示在封面框內，上下或左右留黑邊，不裁切。
- 影片串流改向一般 YouTube 網站取得影音合一格式，與原本的音訊解析並存；取不到影片時自動退回純音訊，已下載的歌曲離線時仍可正常播放。
- 播放頁左上角新增「切換為純聲音／顯示影片畫面」按鈕；切換為純聲音時隱藏影片畫面但聲音不中斷，換下一首時會自動恢復顯示影片。
- 影片歌曲使用獨立的串流網址快取，不會與一般音訊快取混用；影片播放時停用音訊 offload，並把音訊用途標記為影片。
- 開啟此設定後，即使同時開著「隱藏帶影片的音樂」，播放佇列仍會放行影片歌曲，App 內搜尋與首頁也會顯示影片歌曲；Android Auto 與語音入口仍尊重隱藏設定。
- TV 版目前沒有獨立的影片播放頁，維持純音訊；底部播放列只顯示封面圖，不會播放影片。
- 版本 code 332；無資料庫 schema 變更。
- 預設設定調整：音樂錄影帶播放關閉、允許外部修改收藏開啟、啟用高更新率關閉、主題跟隨系統自動切換；不變更版本號。

### English

- Added the "Music video playback" setting (off by default). When enabled, songs with a YouTube music video show the video on the phone player page at 360p; it needs a network connection. The video is letterboxed inside the square artwork area (black bars, no cropping).
- Video streams are requested from the regular YouTube site in a muxed format, alongside the existing audio path. If a video stream cannot be resolved, playback falls back to audio, and downloaded songs keep working offline.
- The player page now has a "switch to audio only / show video" button that hides the video surface while audio continues; the next song restores video automatically.
- Video songs use a separate stream URL cache so audio and video URLs never mix. Audio offload is disabled for video items, and the audio usage is marked as movie content.
- With this setting on, the playback queue keeps video songs even when "Hide video songs" is also on, and video songs stay visible in in-app search and home; Android Auto and voice entry points still respect the hide setting.
- The TV has no dedicated video page yet and stays audio-only; its now-playing bar shows only the cover and never renders video.
- Version code 332; no database schema change.
- Adjusted default settings: music video playback off, external favorite edits allowed, high refresh rate off, and theme set to follow the system automatically; the version number is unchanged.

## 13.8.5

### 中文

- 開始加入手機版歌詞逐字時間軸編輯器，可調整每個字的開始／結束時間，並將編輯結果保存為手動歌詞。
- 每個字會保留自己的結束時間，字與字之間刻意留下的空隙在存檔後不再消失。
- 產生時間軸骨架時，英文以單字為單位、中日韓文字逐字切分，Emoji 等延伸字元不會被拆壞。
- 編輯器會檢查時間格式與前後順序，無效時禁止儲存；存檔按鈕固定可見，存檔完成後才顯示成功提示，並修正左右版面比例與時間進位的誤判。
- 儲存時會保留只有時間的空白行，含多個時間標記的一般歌詞行也能正確解析。
- 版本 code 331；無資料庫 schema 變更。

### English

- Added the first version of the mobile word-timing lyrics editor, allowing per-word start/end times to be adjusted and saved as manual lyrics.
- Each word now keeps its own end time, so intentional gaps between words survive saving.
- Skeleton generation keeps English words whole, splits CJK text per character, and no longer breaks emoji or other extended characters.
- The editor now validates time format and ordering, blocks saving invalid values, keeps the save button visible, shows the success message only after saving completes, and fixes the pane ratio and false positives from time rounding.
- Saving now keeps blank timestamp-only lines, and ordinary lyrics lines with several timestamps are parsed correctly.
- Version code 331; no database schema change.

## 13.8.4

### 中文

- 改善隱藏歌手管理：可從內容設定頁直接輸入 YouTube 頻道 ID 新增歌手，並修正歌手選單關閉後的儲存可靠性。
- 內容設定與說明文字補上繁體中文、簡體中文翻譯。
- 版本 code 330；無資料庫 schema 變更。

### English

- Improved hidden artist management: artists can be added directly from Content Settings with a YouTube channel ID, and saving from the artist menu remains reliable after dismissal.
- Added Traditional and Simplified Chinese translations for the content filter settings.
- Version code 330; no database schema change.

## 13.8.3

### 中文

- 內容過濾設定新增封鎖疑似 AI 生成歌手與隱藏播客選項；首頁與搜尋結果會套用設定。
- 可從 YouTube 歌手選單將歌手加入隱藏名單，之後從首頁與搜尋結果排除。
- 版本 code 329；無資料庫 schema 變更。

### English

- Added content filters for suspected AI-generated artists and podcasts; the settings apply to Home and Search results.
- Artists can be added to a hidden list from the YouTube artist menu and are then excluded from Home and Search results.
- Version code 329; no database schema change.

## 13.8.2

### 中文

- Android Auto（車機）新增「釘選歌單」區塊：在 App 內對歌單長按選單釘選（速度撥號）的歌單，會出現在車機根目錄的「釘選歌單」區塊中（上限 10 筆），點開即可瀏覽與播放；區塊可在 Android Auto 設定中開關與排序。本機歌單與已收藏的遠端歌單走本機快取（離線可瀏覽）；未收藏的遠端歌單（如 Mix）以線上方式載入，離線時顯示提示。舊版已儲存過區塊排序的裝置，更新後新區塊會自動附加在清單最後並預設啟用。
- 車機支援「下一首播放」與「加入佇列」：Android Auto 歌曲項目長按選單中的「下一首播放」「加入佇列」現在可用（先前會靜默失敗），插入位置由 Android Auto 決定；此路徑不套用「防止佇列重複歌曲」與隨機模式手動插入順序（那是 App 內操作與下方自訂指令的行為）。
- 新增 PLAY_NEXT／ADD_TO_QUEUE 自訂指令（帶媒體 ID 參數），供信任的控制器（如語音助手、小工具等外部整合）以會話層級插入佇列；此路徑遵循「防止佇列重複歌曲」設定與隨機模式下的手動插入順序。
- 版本 code 328；無資料庫 schema 變更。

### English

- Android Auto gains a "Pinned playlists" section: playlists pinned in the app UI via the long-press menu (speed dial) appear under the new root section (up to 10), browsable and playable right from the car; the section can be toggled and reordered in Android Auto settings. Local playlists and saved remote playlists are served from the local cache (offline-capable); remote playlists pinned without being saved to the library (e.g. a Mix) load online and show a hint when offline. Devices with a previously saved section order get the new section appended and enabled automatically.
- "Play next" and "Add to queue" now work on Android Auto: the per-item content actions in the car's song menus used to fail silently — they now resolve and dispatch correctly. The insertion position is decided by Android Auto; this path does not apply the prevent-duplicate-tracks setting or the manual shuffle insertion order (those apply to in-app actions and the custom commands below).
- New PLAY_NEXT / ADD_TO_QUEUE custom commands (parameterized by media ID) let trusted controllers such as voice assistants or widgets insert into the queue at session level; this path honors the prevent-duplicate-tracks setting and the manual insertion order under shuffle.
- Version code 328; no database schema change.

## 13.8.1

### 中文

- 車機（Android Auto）「YouTube 建議歌單」離線可見：每次成功載入的建議歌單清單會保存在本機，沒有網路（隧道、地下停車場等）時改顯示最後一次成功載入的清單，不再整片空白；單一建議歌單的內容仍需連網載入，離線時會顯示「無法載入歌單內容，請確認網路連線」提示。
- 未同步完成的已存歌單可線上補救：剛收藏、同步尚未成功的歌單，在車機上瀏覽或播放時若本機沒有歌曲快取，會自動連線載入一次歌單內容；離線時顯示「歌曲尚未同步，連線後即可載入」或「目前離線，無法播放此歌單」提示，不再靜默失敗。
- 已同步過的歌曲快取行為不變，資料庫 schema 無變更。
- 版本 code 327。

### English

- The Android Auto "Mixes" (YouTube suggested playlists) list now works offline: every successfully loaded list is kept on the device, and when there is no network connection (tunnels, underground parking, etc.) the last known list is shown instead of an empty node; individual suggested playlist contents still require a connection and show a "Can't load this playlist" hint when offline.
- Un-synced saved playlists can now self-heal online: for a playlist that was saved but never finished syncing, browsing or playing it on the car with no local song cache fetches the contents once from YouTube; when offline, a "Songs not synced yet" or "Offline — this playlist can't be played right now" hint is shown instead of failing silently.
- Previously synced song caches behave as before; no database schema change.
- Version code 327.

## 13.7.96

### 中文

- 相框KTV、相框KTV2 與 TV 相框的設定頁新增「人聲減弱」開關：開啟後播放中的歌曲會壓低中間的人聲（以左右聲道抵消方式處理），保留低頻的鼓與貝斯，適合跟著唱。三個相框的開關共用同一份狀態，在任何一邊開或關都會同步。
- 效果為行程內即時套用：離開相框畫面（返回、切到其他頁面、關閉 TV 相框）會自動關閉並恢復完整人聲；開關設定面板或把 App 切到背景（音樂繼續播）不會影響。App 完全重啟後預設關閉，要再進相框手動開啟。
- 限制：此做法開啟後聲音接近單聲道（立體聲寬度消失），且對人聲帶寬度效果或大量和聲的歌曲可能殘留淡淡人聲，程度視混音而定。
- 版本 code 326。

### English

- The photo frame KTV, photo frame KTV 2, and TV photo frame settings pages gain a "Vocal reduction" toggle: while enabled, the currently playing song has its centre-panned vocals reduced via left/right channel cancellation, keeping low-frequency drums and bass so you can sing along. The three frames share one state; toggling it in any of them applies everywhere.
- The effect applies immediately within the app session: leaving a frame screen (back navigation, switching to another page, or closing the TV frame) turns it off and restores the full vocals automatically. Opening/closing the settings panel or backgrounding the app while music keeps playing does not affect it. After a full app restart it defaults to off and must be re-enabled from a frame settings page.
- Limitations: the output becomes effectively mono while enabled (stereo width collapses), and songs with wide-stereo vocals or heavy backing harmonies may keep a faint vocal residue depending on the mix.
- Version code 326.

## 13.7.95

### 中文

- 「喜愛的歌曲」新增「自訂」排序：在排序選單選擇「自訂」後，每首歌右側會出現拖曳把手，可以按住把手上下拖動，自行排列喜愛歌曲的順序；順序只存在手機本機，不會同步到 YouTube Music，也不影響其他排序方式的切換。
- 首次切到「自訂」時，順序會沿用目前「加入時間（新到舊）」的排列，不會跳動；之後新按讚的歌會排在已排過的歌曲之後，取消按讚再重新按讚的歌同樣排到後面。
- 喜愛清單的排序偏好改為獨立記憶（原本與「收藏歌曲」分頁共用一組設定），更新後喜愛清單的排序會回到預設的加入時間排序，請重新選擇一次。
- Android Auto（車機）瀏覽「喜愛的歌曲」時，若本機排過自訂順序會跟著採用；沒排過則維持原本的加入時間排序。
- 版本 code 325；資料庫 schema 由 38 升級到 39（`song` 表新增一個排序欄位，Room 自動遷移），升級不需手動操作，資料不受影響。

### English

- "Liked songs" now offers a "Custom order" sort: pick "Custom order" from the sort menu and a drag handle appears on each row, letting you press and hold it to drag songs into your own order. The order is stored locally only — it is not synced to YouTube Music and does not affect the other sort options.
- The first switch to custom order keeps the current "date added (newest first)" arrangement, so nothing jumps; songs liked afterwards are placed after the arranged songs, and a song that is unliked and liked again goes to the back too.
- The liked playlist now stores its sort preference separately (it used to share one with the library "Songs" tab); after updating, the liked playlist's sorting resets to the default date-added order once.
- Android Auto now follows the local custom order when browsing liked songs; without one it keeps the previous date-added ordering.
- Version code 325; the database schema moves from 38 to 39 (a new ordering column on the `song` table via Room auto-migration). The upgrade is automatic and does not affect existing data.

## 13.7.94

### 中文

- 修正 TV 相框剛進入時容易誤跳出「部分照片無法讀取。請確認 USB 連線…」的問題：剛進入相框、USB 隨身碟還沒準備好時，程式會先把這個訊息壓住約 5 秒，真的持續讀不到才會顯示；若照片隨後恢復正常輪播，訊息會自動撤銷不會出現。「完全沒有照片可播放」的提示也同樣等 5 秒才顯示。
- 單張照片讀取失敗改為靜默跳過：不再因為一兩張壞照片就把整體狀態設為錯誤，幾百張照片中壞一兩張會直接跳過繼續輪播，不顯示任何錯誤（手機與 TV 相框都適用）。
- 版本 code 324；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed the TV photo frame flashing "Some photos cannot be read. Check the USB connection…" right after entering: when the frame opens before a USB stick has finished mounting, the message is now held back for about 5 seconds and only shown if it truly persists; if photos recover and keep playing, the message is dropped automatically. The "nothing readable to play" hint waits out the same grace period.
- A single unreadable photo is now skipped silently: one or two bad photos among hundreds no longer raise a catalog-wide error — playback just skips them and keeps going, with no error shown (applies to both the phone and TV photo frames).
- Version code 324; no database schema change and no data migration is required.

## 13.7.93

### 中文

- 播放與音訊設定的「其他」區塊新增「開啟 App 時自動進入相框」開關（預設關閉）：開啟後，每次開啟 App 都會自動跳到主選單的相框畫面——FOSS 版跳到相框KTV、GMS 版跳到相框KTV2，方便上車點一下圖示就進入相框模式；旋轉畫面、切回 App 或從最近使用重新開啟不會重複跳轉。透過小工具、辨識、更新通知或深連結等指定畫面開啟 App 時也不會跳轉。
- TV 版同樣支援：在 TV 相框的「顯示」設定加入相同開關（預設關閉），開啟後 TV 版開啟 App 會直接進入 TV 相框。
- 版本 code 323；無資料庫 schema 變更，升級不需遷移資料。

### English

- Added an "Open the photo frame when the app starts" switch (off by default) to the Misc section of the Player and audio settings: when enabled, every fresh app open jumps straight to the photo frame shown in the main menu — Photo frame KTV on FOSS builds, Photo frame KTV 2 on GMS builds — so a single tap on the launcher icon enters frame mode in the car. It does not re-trigger on rotation, when switching back to the app, or when reopening from recents, and it is skipped when the app is opened for something specific such as a widget, recognition, updater, shortcut or deep link.
- The TV build supports the same behavior: the same switch (off by default) was added to the TV frame's Display settings, and the TV app opens straight into the TV frame when enabled.
- Version code 323; no database schema change and no data migration is required.

## 13.7.92

### 中文

- 修正 Android Auto（車機）一連上就一直轉圈、無法開啟 app 的問題。原因是播放服務啟動後，播放核心（媒體工作階段）要稍晚才建立好；Android Auto 一連上就立刻連線，此時服務只能交出內部專用連線，Android Auto 無法使用也不會重試，畫面就一直轉圈。現在改為服務啟動時先讀完設定、當場把播放核心建立好，確保車機連進來就能拿到正確連線。此時前台通知已先送出，不會被系統判定逾時。
- 另外把 Android Auto 瀏覽根目錄標記為可瀏覽（isBrowsable），加強部分車機版本載入子項目時的相容性。
- 版本 code 322；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed Android Auto spinning forever and never opening the app on connect. The playback core (media session) was built slightly after the service started, but Android Auto binds immediately on connect; the service could only hand back its internal binder, which Android Auto cannot use and does not retry, so the car screen kept spinning. The service now reads its settings and builds the playback core synchronously on startup, so a connecting car browser always gets a valid session. The foreground notification is already posted by then, so the system does not time out.
- Also marked the Android Auto browse root as browsable (isBrowsable) to improve compatibility when some car versions load its children.
- Version code 322; no database schema change and no data migration is required.

## 13.7.91

### 中文

- 相框沒有照片可顯示時，改為直接顯示目前播放歌曲的封面：三個相框（相框KTV、TV版相框KTV、相框KTV2）都適用——未導入任何照片、照片全部讀取失敗，或相框KTV2 雲端來源還沒有照片時，背景不再是一片黑色，而是顯示與播放頁相同的歌曲封面，換歌時封面跟著換。封面同樣遵守「完整顯示／裁切填滿」設定，歌詞、時鐘、歌曲資訊與操作列照舊疊在上方；歌曲沒有封面資訊時維持原本黑畫面。
- 版本 code 321；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frames now show the current song's cover art when there is no photo to display: applies to all three frames (Photo frame KTV, the TV frame and Photo frame KTV 2). When no photos are imported, every photo is unreadable, or the Photo frame KTV 2 cloud source has no photo yet, the background shows the same cover as the player page instead of plain black, and it follows the current song as playback changes. The cover honors the fit/crop setting while lyrics, the clock, song info and the control row stay on top; if the song has no cover, the screen stays black as before.
- Version code 321; no database schema change and no data migration is required.

## 13.7.90

### 中文

- 徹底停用一起聽（Listen Together）功能：之前只是隱藏了選單入口，功能本體仍留在程式裡，裝置上殘留的房間連線資訊可能在網路恢復時自動重新加入房間，讓播放頁出現「Listening Together」並被房間控制播放。現在移除最後幾個殘留入口（連結自動加入、通知按鈕接收器、內部頁面路由），一起聽的連線系統再也不會被啟動，播放行為完全回到一般模式。
- 升級注意：若裝置曾進過一起聽房間，建議安裝後強制關閉 App 再重新開啟，讓舊的連線狀態徹底清掉。
- 版本 code 320；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fully disabled the Listen Together feature: previously only the menu entries were hidden, but the feature engine stayed in the app. A leftover room session on the device could silently rejoin a room when the network recovered, showing "Listening Together" on the player and letting the room control playback. The last remaining activation paths (invite-link deep link, notification action receiver, internal navigation routes) are now removed, so the Listen Together connection system can never start again and playback behaves fully normally.
- Upgrade note: if the device has ever joined a Listen Together room, force-stop the app once after installing and reopen it to clear the old connection state.
- Version code 320; no database schema change and no data migration is required.

## 13.7.89

### 中文

- 播放頁面頂部不再顯示一起聽的「Listening Together／Hosting Listen Together」英文標題，改為與一般播放相同（例如「現在播放」），下方歌單名稱照舊顯示。
- 播放頁面在上一首、播放／暫停、下一首按鈕下方新增音量調整滑桿（與右下角三點選單最上方的音量調整相同），直式與橫式畫面都會顯示；全螢幕歌詞模式仍會隨按鈕一起隱藏。
- 版本 code 319；無資料庫 schema 變更，升級不需遷移資料。

### English

- The player page no longer shows the Listen Together "Listening Together / Hosting Listen Together" header; it now shows the same "Now Playing" title as normal playback, with the queue title below unchanged.
- The player page now has a volume slider below the previous / play-pause / next buttons (the same slider as the one at the top of the three-dot menu). It shows in both portrait and landscape; full-screen lyrics mode still hides it together with the buttons.
- Version code 319; no database schema change and no data migration is required.

## 13.7.88

### 中文

- 修正部分歌曲播放到一半失敗（錯誤代碼 IO_UNSPECIFIED (2000)，Source error／EOFException）：YouTube 對某些串流來源只會給前段資料就切斷連線，原本重試時會一再挑中同一個來源直到重試次數用完。現在偵測到這種「播放中途被斷線」時，會把該串流來源標記為這首歌失敗，重試自動改用下一個備援串流來源，大多數情況不必再手動重試或調整串流來源設定。
- 版本 code 318；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed some songs failing mid-playback (error code IO_UNSPECIFIED (2000), Source error / EOFException): YouTube sometimes serves only the first portion of a stream from a given source and then cuts the connection, and retries previously kept re-picking the same source until the retry limit was hit. When such a mid-stream cut is detected, the source is now marked as failed for that song and the next retry automatically falls through to the next fallback stream source, so manual retries or stream-source setting changes are no longer needed in most cases.
- Version code 318; no database schema change and no data migration is required.

## 13.7.87

### 中文

- 點歌網頁的搜尋結果從 20 筆減為 10 筆，縮短清單長度。
- 點歌網頁的搜尋結果與待播清單改為兩行式排版：第一行顯示封面、歌名與歌手資訊，插播／加到最後／上下移／移除等按鈕移到第二行，直式手機畫面上歌名不再被按鈕擠壓省略。
- 版本 code 317；無資料庫 schema 變更，升級不需遷移資料。

### English

- The song-request page's search results are trimmed from 20 to 10 items.
- The song-request page's search results and upcoming queue now use a two-line layout: the first line shows the cover, title, and artist info, while the play-next / add-to-end / move / remove buttons move to a second line, so titles are no longer squeezed off-screen on portrait phones.
- Version code 317; no database schema change and no data migration is required.

## 13.7.86

### 中文

- TV 版相框KTV 開場照片改為隨機：原本每次開啟都固定顯示同一張（清單中第一張方向符合螢幕的照片），現在從所有方向符合的照片中隨機挑一張當開場；方向符合的照片不止一張時，開場畫面不再固定同一張。開場瞬間顯示的速度與其他照片的播放順序不變。
- 版本 code 316；無資料庫 schema 變更，升級不需遷移資料。

### English

- The TV photo frame KTV now opens on a random photo: previously every start showed the same first photo (the first screen-matching photo in the catalog order); when more than one screen-matching photo exists, the opening photo is no longer fixed. The instant opening display and the playback order of the remaining photos are unchanged.
- Version code 316; no database schema change and no data migration is required.

## 13.7.85

### 中文

- 點歌網頁的待播清單支援調整順序：每首歌加上移／下移按鈕（無法移動到正在播放的歌之前），隨機播放模式下照 App 內佇列的同一套方式重建播放順序。
- 點歌狀態的自动輪詢從每 4 秒放寬到每 10 秒，操作後與切到點歌分頁時仍會立即刷新；一起聽訪客的防護不變。
- 版本 code 315；無資料庫 schema 變更，升級不需遷移資料。

### English

- The song-request page's upcoming queue can now be reordered: each row gains move-up / move-down buttons (cannot move past the playing song), and shuffle mode rebuilds the playback order the same way the in-app queue does.
- The song-request status polling is relaxed from every 4 seconds to every 10 seconds; actions and opening the song-request tab still refresh immediately. Listen Together guest protection is unchanged.
- Version code 315; no database schema change and no data migration is required.

## 13.7.84

### 中文

- 相框KTV 掃碼點歌：手機掃描相框設定裡原本的 QR code 開啟的網頁，現在同頁多了「點歌」分頁——可搜尋歌曲、插播、加到待播清單最後、移除待播歌曲，並顯示目前播放與待播清單（每 4 秒自動更新）。三個相框（相框KTV、相框KTV2、TV版相框KTV）都支援；相框KTV2 的設定頁也補上 QR code 與網址顯示。
- 傳照服務生命週期變更：原本只有設定頁的傳照區塊開著時服務才運行，現在只要相框畫面在前景就持續運行，退出設定頁不受影響；完全離開相框畫面才停止。設定頁的傳照區改為只顯示狀態、QR code 與已收照片管理。同一個 port（38747）、同一個網址，未新增第二個服務。
- 「一起聽」訪客透過網頁的點歌變更（插播／加到最後／移除）會被拒絕，與 App 內規則一致；原有照片傳送功能不受影響。
- 版本 code 314；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame KTV song requests: the phone page opened by the existing photo-transfer QR code in the frame settings now has a "Song requests" tab — search songs, play next, add to the end of the queue, remove queued songs, and see the now playing and upcoming queue (auto-refreshed every 4 seconds). All three frames support it (Photo frame KTV, Photo frame KTV 2, TV photo frame KTV); the Photo frame KTV 2 settings also gained the QR code and address display.
- Receiver lifecycle change: the transfer service used to run only while the settings section was open; it now runs whenever the photo frame screen is in the foreground, survives leaving the settings page, and stops only after the frame screen is closed. The settings section now only shows the status, QR code, and received-photo management. Same port (38747), same URL, no second service added.
- Listen Together guests are refused queue changes (play next / add to end / remove) from the web page, matching the in-app rule; the existing photo transfer is unaffected.
- Version code 314; no database schema change and no data migration is required.

## 13.7.83

### 中文

- 修正語音「上一首」在歌的中間永遠只會把目前這首重播、不切歌：語音指令原本走 Media3 的 `seekToPrevious()`，依其契約（預設 3 秒規則）位置超過 3 秒就重播目前歌曲；改用 `seekToPreviousMediaItem()` 直接切到佇列的上一首。任何位置都會真的切歌，且回覆歌名與實際切過去的一致；沒有上一首時照舊回「沒有上一首」。App 內按鍵的「3 秒內重播」維持標準互動不變。
- 版本 code 313；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix the voice "previous" command only restarting the current song instead of switching, whenever playback was past 3 seconds: the command used Media3's `seekToPrevious()`, which by contract replays the current song past the default 3-second threshold; it now uses `seekToPreviousMediaItem()` to jump to the queue's actual previous song. Switching now works from any position, and the announced song title matches the one actually played; with no previous song the "no previous" reply is unchanged. The in-app button's replay-within-3-seconds behavior stays as is.
- Version code 313; no database schema change and no data migration is required.

## 13.7.82

### 中文

- 語音控制新增音量指令：大聲一點（`volume_up`）、小聲一點（`volume_down`，每次 10%）、直接指定（`volume_set`，收 0～100 整數或 0～1 小數，也收「最大」「靜音」）、查目前音量（`volume_get`）。調整的是播放畫面那條 App 內音量滑桿的值，不會動到系統音量；睡眠計時與導航壓低等機制照舊各自疊加，「一起聽」房主也會照常同步新音量，回傳結果帶套用後的音量百分比（`status=volume`、`volume` 欄位）。
- 版本 code 312；無資料庫 schema 變更，升級不需遷移資料。

### English

- Voice control gains volume commands: louder (`volume_up`), quieter (`volume_down`, 10% per step), direct set (`volume_set`, accepts a 0–100 whole number or 0–1 decimal, plus 最大/max and 靜音/mute), and a current-level query (`volume_get`). They change the app's own player volume — the slider on the player screen — not the system volume; sleep timer and audio-focus ducking keep multiplying on top, and Listen Together hosts still sync the new level to the room. Results carry the applied level (`status=volume`, `volume` extra as a 0–1 fraction with the spoken message in percent).
- Version code 312; no database schema change and no data migration is required.

## 13.7.81

### 中文

- 修正語音控制完全無作用：接收器把 `onReceive` 的 context 直接拿去建立 MediaController，該 context 被 Android 禁止綁定服務（`ReceiverCallNotAllowedException`），所有指令都在收到後立刻失敗。改用應用程式層級的 context 綁定媒體服務後，暫停、播放、循環模式等指令才會真正生效。
- 修正語音點歌從未真正播放、且會清空原本佇列：接收器送出的歌曲 ID 不是媒體服務認得的格式，服務端解析成空佇列後仍回報成功，導致小助手說「正在播放」但什麼都沒播、播放清單被清掉。點歌改走服務的語音搜尋佇列（含自動電台接續）、播喜愛清單改走喜愛清單節點，並在回報成功前先確認佇列真的套用完成，失敗時如實回報「執行失敗」。
- 修正語音控制回傳結果遺失：`goAsync()` 之後若再呼叫 receiver 自己的 `setResult*()` 會丟出例外並被吞掉，呼叫端永遠只收到「取消＋空結果」。改為把結果寫入 `goAsync()` 回傳的 PendingResult，小助手現在能收到正確的狀態與歌曲資訊。
- 版本 code 311；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix voice control doing nothing at all: the receiver built the MediaController from the `onReceive` context, which Android forbids from binding services (`ReceiverCallNotAllowedException`), so every command failed immediately after delivery. Binding the media service through the application context makes pause, play, repeat mode and other commands actually work.
- Fix voice song requests never playing and wiping the current queue: the receiver sent bare song IDs that the media session cannot resolve, so the session silently applied an empty queue while the receiver still reported success — the assistant announced playback but nothing played and the queue disappeared. Song requests now go through the session's voice search queue (with its automatic radio continuation) and liked-list playback goes through the liked-playlist node; the receiver also verifies the queue was actually applied before reporting success and honestly reports a failure otherwise.
- Fix voice control results never reaching the caller: after `goAsync()`, calling the receiver's own `setResult*()` throws and the exception was swallowed, so callers always received "canceled + empty". Results are now written to the PendingResult returned by `goAsync()`, so the assistant receives the correct status and song information.
- Version code 311; no database schema change and no data migration is required.

## 13.7.80

### 中文

- 相框KTV 播放途中旋轉螢幕不再重洗牌換圖：播放順序與目前這張改存於 ViewModel（與相框KTV2 相同做法），旋轉只改變版面，會從同一張照片繼續播放；旋轉後目前照片會以新版面尺寸重新解碼，之後的照片也跟隨最新版面，播放不再因此重啟。
- 版本 code 310；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame KTV no longer reshuffles and switches the photo when the screen is rotated during playback: the shuffle order and current photo now live in the ViewModel (same approach as photo frame KTV 2), so rotation only changes the layout and playback resumes at the same photo; the current photo re-decodes at the new layout size after rotation and later photos follow the latest layout, without restarting playback.
- Version code 310; no database schema change and no data migration is required.

## 13.7.79

### 中文

- 相框KTV2 的操作列新增歌詞偏移 −／＋按鈕，與相框KTV 相同：每按一次 50ms（僅在開啟「顯示歌詞」時顯示），並與歌詞頁共用同一首歌的偏移值；在相框內更換歌詞來源後，該首歌的偏移會歸零。
- 相框KTV 與相框KTV2 的上方資訊列與操作列整併為同一份共用元件；除上述新增的偏移按鈕外，畫面外觀與操作不變，之後兩邊的功能不會再各改一份。
- 版本 code 309；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame KTV 2 gains the same lyrics offset −/+ buttons as photo frame KTV: 50ms per tap (shown only when "Show lyrics" is on), sharing the per-song offset with the lyrics page, and switching the lyrics source inside the frame resets that song's offset to zero.
- The top info and control rows of photo frame KTV and photo frame KTV 2 are consolidated into one shared component; apart from the new offset buttons above, visuals and behavior are unchanged, so future changes no longer need to be made twice.
- Version code 309; no database schema change and no data migration is required.

## 13.7.78

### 中文

- 清理相框照片瀏覽器的重複實作，手機、相框 KTV2 與 TV 共用同一份瀏覽元件，保留 TV 的遙控器焦點與空畫面行為。
- 排除 opencc4j 未使用的 jieba 詞頻資源，並移除相框 KTV2 舊版狀態字串、已移除操作的舊字串與無用 import；簡轉繁所需字典保留。
- 版本 code 308；無資料庫 schema 變更，升級不需遷移資料。

### English

- Deduplicated the photo browser so the phone frame, Photo frame KTV 2, and TV frame share one implementation while retaining TV remote focus and empty-state behavior.
- Excluded opencc4j's unused Jieba word-frequency resource and removed stale Photo frame KTV 2 state strings, removed-action strings, and unused imports; the dictionaries required for Simplified-to-Traditional conversion remain packaged.
- Version code 308; no database schema change and no data migration is required.

## 13.7.77

### 中文

- 更新頁的「請檢查更新」標題與按鈕改為「立即檢查更新」；按鈕在裝置已知最新版本時，文字後方以括號顯示該版本編號（例如「立即檢查更新（13.7.76）」），完成檢查後仍照舊顯示「最新：版本號」。
- 版本 code 307；無資料庫 schema 變更，升級不需遷移資料。

### English

- The update page title and button now read "Check for updates now"; when the device already knows the latest release, the button shows that version in parentheses (e.g. "Check for updates now (13.7.76)"), and after a completed check it still shows "Latest: version" as before.
- Version code 307; no database schema change and no data migration is required.

## 13.7.76

### 中文

- 相框KTV2 新增與相框KTV 相同的相片併排功能，並補齊雲端（Drive）輪播：直式（螢幕直立）播放時把兩張橫式照片上下堆疊成一個間隔，橫式播放時把兩張直式照片左右併排，方向不合的照片在找不到合適搭檔時退回單張並延後重試，旋轉裝置後的新間隔會依當下方向重新併排。本機來源沿用同一套播放引擎併排，Drive 來源的墊檔預先下載、歌詞與操作列均不受影響。
- 版本 code 306；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame KTV 2 gains the same photo pairing as frame KTV, now covering the Drive cloud slideshow: in portrait orientation two landscape photos stack in one interval, in landscape orientation two portrait photos show side by side, mismatched photos fall back to a single photo and wait for a later partner retry, and new intervals after rotation pair by the current orientation. The local source pairs through the same playback engine as before, and the Drive prefetch, lyrics, and control row keep working unchanged.
- Version code 306; no database schema change and no data migration is required.

## 13.7.75

### 中文

- 修正 Paxsenix 歌詞比對把秒當毫秒的問題：時間差改回以秒計算（2 秒／5 秒／10 秒），同名不同歌手的歌不再排到正確歌手前面，例如 `唯一 - G.E.M. 鄧紫棋` 不會再誤抓王力宏的版本而顯示空白。
- 版本 code 305；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix Paxsenix lyrics matching that compared seconds against milliseconds: duration difference is now scored in seconds (2s / 5s / 10s), so same-title tracks by other artists no longer outrank the correct artist; e.g. `唯一 - G.E.M.` no longer picks the Wang Leehom version and shows blank.
- Version code 305; no database schema change or data migration.

## 13.7.74

### 中文

- 相框 KTV 歌詞改為兩段式並行抓取：每個已啟用來源只查一次（LyricsPlus、Paxsenix 即使在設定中關閉也照查，不再重複問同一批來源），最快回來的同步歌詞先顯示，讓畫面不再空白等待；25 秒內 LyricsPlus 或 Paxsenix 有逐字歌詞就直接升級替換。
- 先顯示的那一筆會在約 0.4 秒的短窗內比較，逐字歌詞優先、其次依設定的來源順序，避免只因回得快就永久顯示較差的來源；已顯示逐字歌詞後不會被降級。
- 若其他元件（例如手機歌詞頁）在相框抓完後才寫入沒有時間軸的歌詞，相框會再自動補抓一次（每首歌最多一次），避免整首歌沒有歌詞可顯示。
- 離線時直接跳過抓取，不再每首歌空等來源逾時；沿用每家 8 秒、整體 25 秒的上限；手動挑選的歌詞仍優先保留。
- 版本 code 304；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame KTV lyrics now fetch in two parallel stages: every enabled provider is searched once (LyricsPlus and Paxsenix are searched even when switched off, and the same providers are no longer asked twice), the fastest synced lyrics show immediately so the overlay is never blank, and word-synced LyricsPlus or Paxsenix lyrics upgrade it within 25 seconds.
- The early pick is chosen inside a ~0.4s window that prefers word-synced lyrics and then the configured provider order, so a quick but worse source no longer sticks; once word-synced lyrics are showing they are never downgraded.
- If another component (for example the phone lyrics pane) writes lyrics without a time axis after the frame finished fetching, the frame fetches once more (at most once per track) so the line does not stay empty.
- Offline playback skips the fetch instead of waiting out provider timeouts for every track; the per-provider 8s and overall 25s limits stay, and manual picks are still kept.
- Version code 304; no database schema change or data migration.

## 13.7.73

### 中文

- TV 相框進入時焦點改停在播放／暫停按鈕，方便直接用遙控器暫停或繼續。
- 版本 code 303；無資料庫 schema 變更，升級不需遷移資料。

### English

- The TV photo frame now puts initial focus on the play/pause button, so the remote can pause or resume right away.
- Version code 303; no database schema change or data migration.

## 13.7.72

### 中文

- 手機版相框 KTV 播放時保持螢幕亮著，離開相框恢復原本休眠設定。
- 相框 KTV、相框 KTV2、TV 相框的操作列移除關閉 X 按鈕，離開改用返回鍵。
- 版本 code 302；無資料庫 schema 變更，升級不需遷移資料。

### English

- The phone photo frame KTV keeps the screen on during playback and restores the previous sleep setting after leaving.
- Removed the close X button from the control rows of Photo frame KTV, Photo frame KTV 2, and the TV photo frame; use Back to exit instead.
- Version code 302; no database schema change or data migration.

## 13.7.71

### 中文

- 語音控制補上六個缺口：查現在播什麼（`now_playing`，回歌名加歌手）、照歌手播放（`play_artist`，只講歌手時播該歌手的一首並回真的播了哪首）、沒歌時繼續播先播喜愛清單（都沒有才回請先點歌）、循環可直接指定關／全部／單曲加查目前是哪一種（`repeat_off`、`repeat_all`、`repeat_one`、`repeat_state`）、重複收藏直接回已經收藏過了（`already_liked`／`already_unliked`）、補停止（`stop`，聲音停住、清單留著可再繼續）；動作說明見 `docs/voice-control.md`。
- 版本 code 301；無資料庫 schema 變更，升級不需遷移資料。

### English

- Voice control fills six gaps: current-song lookup (`now_playing`, returns title plus artist), play by artist (`play_artist`, plays one song by that artist and reports which one), resume with an empty queue plays favorites first (asks for a song only when favorites are empty too), direct repeat set plus state query (`repeat_off`, `repeat_all`, `repeat_one`, `repeat_state`), repeat likes return `already_liked` / `already_unliked`, and a new `stop` (sound stops, queue kept for resume); see `docs/voice-control.md`.
- Version code 301; no database schema change or data migration.

## 13.7.70

### 中文

- 新增語音控制公開入口：任何語音助手不用開畫面也能點歌和控制（傳歌名播放、喜愛清單、播放、暫停、下一首、上一首、收藏、取消收藏、循環模式開關），歌名播放走本地加線上搜尋，沒啟動也能冷啟動播放，每個動作都回明確結果；動作說明見 `docs/voice-control.md`。
- 隱私設定新增「語音控制」群組：允許外部播放控制（預設開）、允許外部改收藏（預設關，打開前會提醒任何 App 都能改）。
- TV 相框補上歌詞偏移 −／＋按鈕（每次 50ms，範圍 ±3000ms），與手機相框共用同一首歌的偏移值；「顯示歌詞」關閉時按鈕跟著隱藏，更換歌詞來源後該首歌的偏移歸零。
- 版本 code 300；無資料庫 schema 變更，升級不需遷移資料。

### English

- New public voice control entry: any voice assistant can request songs and control playback without opening the screen (play by song name, liked list, play, pause, next, previous, like, unlike, repeat toggle). Song-name playback searches local plus online sources, cold-starts playback when idle, and every action returns an explicit result; see `docs/voice-control.md`.
- Privacy settings gain a "Voice control" group: allow external playback control (on by default) and allow external favorite edits (off by default, with a warning that any app can edit favorites before turning it on).
- The TV photo frame gains lyrics-offset −/+ buttons (50ms per tap, clamped to ±3000ms), sharing the same per-song offset as the phone frame; the buttons hide when Show lyrics is off, and the offset resets after switching lyrics source.
- Version code 300; no database schema change or data migration.

## 13.7.69

### 中文

- 相框操作列的更換歌詞來源按鈕改為跟隨「顯示歌詞」設定：未開啟顯示歌詞時隱藏；相框 KTV 的歌詞偏移 −／＋按鈕同樣只在開啟顯示歌詞時顯示。手機、TV 與相框 2 共用此行為。
- 版本 code 299；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame control-row lyrics buttons now follow the Show lyrics setting: the switch-lyrics-source button is hidden when Show lyrics is off, as are the frame KTV lyrics-offset −/+ buttons. This applies to the phone, TV, and frame 2 photo frames.
- Version code 299; no database schema change or data migration.

## 13.7.68

### 中文

- 相框頂部控制層外層留白頂部為 4dp、底部歸零；操作列圖示取消上移、改為在觸控區內垂直置中，上下留白一致；操作列圖示透明度改為 70%。
- 相框 KTV 操作列歌詞圖示後新增歌詞偏移 −／＋按鈕，每次 50ms（範圍 ±3000ms），與歌詞頁的歌詞偏移功能共用同一首歌的偏移值；偏移以資料庫原子單欄更新寫入，快速連點不會遺失次數，也不會覆寫播放時間等其他欄位，上限夾取由 SQL 執行。
- 相框 KTV 更換歌詞來源後，該首歌的歌詞偏移歸零（只套用於相框 KTV；歌詞頁與其他相框頁的既有偏移保留）。
- 版本 code 298；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame top overlay outer padding is now 4dp on top and zero at the bottom; control-row icons are now vertically centered in their touch targets instead of lifted, with equal top and bottom insets; control-row icon opacity set to 70%.
- Photo frame KTV control row gains lyrics-offset −/+ buttons after the lyrics icon, adjusting by 50ms per tap (±3000ms range) and sharing the same per-song offset as the lyrics page dialog; the offset is written with an atomic single-column database update, so rapid taps never lose increments and other columns (e.g. play time) are never reverted from a stale snapshot, with clamping done in SQL.
- Switching the lyrics source in Photo frame KTV resets that song's lyrics offset to zero (frame KTV only; offsets elsewhere are preserved).
- Version code 298; no database schema change or data migration.

## 13.7.67

### 中文

- 已存的相框來源在驗證前先生效：信任索引發布後首圖可直接開解，不再等完整驗證、搬家與來源判定跑完。
- 搬家旗只在舊目錄成功初始化後寫入：初始化失敗保留下次重試（僅一次失敗讀取的成本），確認無物可搬才記旗，避免舊照片被靜默跳過。
- 還原傳圖 Coil 磁碟快取為關閉：磁碟快取只存來源位元組，省不掉冷解碼，反而多佔電視儲存。
- 版本 code 297；無資料庫 schema 變更，升級不需遷移資料。

### English

- Apply the saved frame source before validation: the first slide can decode from the trusted index without waiting for full validation, migration, and source detection.
- Write the migration flag only after the legacy catalog initializes: failed initializations keep retrying (costing a single failed read) and the flag is set only when there is confirmed nothing to migrate, so old photos are never silently skipped.
- Revert Coil disk cache to disabled for transferred photos: the disk layer stores source bytes and cannot skip the cold decode while duplicating files on TV storage.
- Version code 297; no database schema change or data migration.

## 13.7.66

### 中文

- 相框索引先信任發布再背景驗證：開機先拿存檔名單開播第一張，不再等全部檢查完；授權失效或檔案遺失在驗證完成後修正。
- 舊相框搬家只跑一次：無物可搬直接記旗，已收到的傳圖不再重複加入，只有資料夾來源才重掃，損壞的傳圖不再卡住旗標。
- 版本 code 296；無資料庫 schema 變更，升級不需遷移資料。

### English

- Publish the trusted frame index before background validation: playback opens with the saved list right away instead of waiting for every check; revoked grants or missing files are corrected once validation finishes.
- Run the legacy frame migration only once: flag it done when there is nothing to migrate, skip already-imported transfers, rescan only for folder sources, and stop corrupt transfers from blocking the flag.
- Version code 296; no database schema change or data migration.

## 13.7.65

### 中文

- TV 相框進場清理多餘掃描：傳圖根目錄 canonical 化只算一次並重用，照片清單與首張釘選合併為一次遍歷（含來源長寬 key，不再因索引回填而釘選失效），無照片時不啟動播放協程，來源判斷改為單次遍歷。
- 版本 code 295；無資料庫 schema 變更，升級不需遷移資料。

### English

- Clean up redundant TV frame entry scans: the transfer root is canonicalized once and reused, the photo list and first-slide pin are computed in a single pass (keyed on source dimensions so backfills no longer stale the pin), no playback coroutine starts with an empty library, and source detection uses one pass.
- Version code 295; no database schema change or data migration.

## 13.7.64

### 中文

- 手機傳入的相框照片只在首次問候一次：收到時記下長寬，之後開機只檢查檔案還在不在，不再逐張重新掃描；開播直接挑符合螢幕方向的照片，首幀不需試解。
- 版本 code 294；無資料庫 schema 變更，升級不需遷移資料。舊索引會在下次開啟時自動補上長寬，之後同樣加速。

### English

- Phone-sent frame photos are now greeted only once: dimensions are recorded on receipt, and later starts only check the files still exist instead of rescanning every photo. Playback opens with a screen-matching photo right away, with no trial decodes for the first slide.
- Version code 294; no database schema change or data migration. Existing indexes backfill their dimensions on the next launch and speed up the same way after that.

## 13.7.63

### 中文

- 相框首張照片加速顯示：首幀最多解碼兩張可讀照片就開播（符合螢幕方向的單張直接播，兩張可湊對就播一對，第二張方向不合就播第二張單張），不再為了湊對連續解碼多張；被跳過的照片保留待播，下一輪照舊湊對輪播。
- 版本 code 293；無資料庫 schema 變更，升級不需遷移資料。

### English

- Faster first photo in the photo frame: the opening slide now decodes at most two readable photos before showing (a screen-matching single shows alone, two pairable photos show as a pair, and a mismatched second photo shows alone as its single), instead of decoding through many photos to complete a pair. Skipped photos stay queued and pair normally from the next slide.
- Version code 293; no database schema change or data migration.

## 13.7.62

### 中文

- 隱藏設定中的「串流來源」入口；各來源維持預設全部啟用，播放解析行為不變。曾手動關閉來源的舊設定會保留（不動資料），只是無法再從 UI 調整。
- 版本 code 292；無資料庫 schema 變更，升級不需遷移資料。

### English

- Hide the Stream sources entry in Settings; all sources stay enabled by default with no change to stream-resolution behavior. Previously saved per-source toggles are preserved (no data change) but can no longer be adjusted from the UI.
- Version code 292; no database schema change or data migration.

## 13.7.61

### 中文

- 隱藏設定 → 帳號下的「整合」入口（一起聽、Discord、LastFM），並移除頂部列一起聽捷徑、播放器選單的一起聽項目及邀請連結自動加入房間；相關程式保留但不再被觸發，不會連接第三方伺服器。已登入 LastFM 或已啟用 Discord 的舊設定會維持原狀（不動資料），只是無法再從 UI 登出或停用。
- 版本 code 291；無資料庫 schema 變更，升級不需遷移資料。

### English

- Hide the Settings → Account → Integrations entry (Listen Together, Discord, LastFM), and remove the top-bar Listen Together shortcut, the player-menu Listen Together item, and invite-link auto-join. The underlying code is retained but unreachable, so the app no longer contacts third-party servers. Previously saved LastFM logins or Discord enablement are left untouched (only the UI to sign out or disable is gone).
- Version code 291; no database schema change or data migration.

## 13.7.60

### 中文

- 相框 KTV 頂部控制層與底部歌詞的外層留白減半，讓照片顯示面積更大。
- 版本 code 290；無資料庫 schema 變更，升級不需遷移資料。

### English

- Halved the outer top padding of the photo frame KTV control overlay and the outer bottom padding of the lyrics overlay to show more of the photo.
- Version code 290; no database schema change or data migration.

## 13.7.59

### 中文

- 重新開啟 LrcLib 歌詞來源，並將歌詞提供者預設優先順序改為 Paxsenix、LyricsPlus、KuGou、Better Lyrics、LrcLib；YouTube 字幕與 YouTube Music 維持在可調整來源之後作為回退來源。
- 修正 LyricsPlus 查詢歌曲時長的單位，避免把已是秒數的 YouTube Music 時長再次除以 1000。
- 手動切換歌詞來源時，所有提供者單次最多查詢 8 秒，整體最多 25 秒；LyricsPlus 不再因 KuGou 等其他來源回傳超過兩筆候選而被跳過。
- 版本 code 289；無資料庫 schema 變更，升級不需遷移資料。

### English

- Re-enabled LrcLib and changed the default lyrics-provider priority to Paxsenix, LyricsPlus, KuGou, Better Lyrics, and LrcLib; YouTube Subtitles and YouTube Music remain after the configurable providers as fallbacks.
- Fixed the LyricsPlus duration parameter so the already-second-based YouTube Music duration is not divided by 1000 again.
- Manual lyrics-source searches now allow up to 8 seconds per provider and 25 seconds overall; LyricsPlus is no longer skipped when KuGou or other providers return more than two candidates.
- Version code 289; no database schema change or data migration.

## 13.7.58

### 中文

- 統一相框、相框 KTV2、TV 相框與照片瀏覽器的主要操作：重新掃描、取消掃描、關閉及重試改用實體外框按鈕；清除操作使用錯誤色按鈕，確認清除使用醒目的錯誤色實體按鈕，提升觸控與遙控器操作的辨識度。
- 版本 code 288；無資料庫 schema 變更，升級不需遷移資料。

### English

- Unified the primary actions in the photo frame, Photo frame KTV 2, TV photo frame, and photo browser: rescan, cancel scan, close, and retry now use visible outlined buttons; clear actions use error-colored buttons, with destructive confirmation shown as a prominent error-colored filled button for clearer touch and remote-control interaction.
- Version code 288; no database schema change or data migration.

## 13.7.57

### 中文

- 簡化數位相框設定中的照片清單：每筆選取項目只保留檔案名稱與刪除按鈕，移除多餘的「照片／資料夾」標籤及照片數量／狀態摘要；頁面上方的照片總數仍保留。
- 清理同步移除的多語言字串；版本 code 287，無資料庫 schema 變更，升級不需遷移資料。

### English

- Simplified the photo list in Photo frame settings: each selected item now keeps only its file name and remove button, removing the redundant Photo/Folder label and photo-count/status summary while retaining the total count at the top.
- Cleaned up the removed localized strings; version code 287, with no database schema change or data migration.

## 13.7.56

### 中文

- 數位相框固定啟用歌詞聲部定位：`v1` 歌詞靠左、`v2` 歌詞靠右、`v1000` 與背景聲部置中；前一句、目前句及後一句都依各自聲部排列，且不受歌詞頁設定開關影響。
- 將原「數位相框」重新命名為「相框KTV」，GMS 的 Drive 相框 2 命名為「相框KTV2」，英文名稱同步改為 Photo frame KTV／Photo frame KTV 2。
- 相框設定移除 KTV 模式開關並固定使用 KTV 歌詞來源與渲染；「顯示歌詞」及「歌詞簡轉繁」的新預設值改為開啟，並移除這兩個選項下方的說明文字。既有使用者保存的顯示歌詞與簡轉繁選擇不被覆蓋。
- 版本 code 286；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame lyrics now always respect voice-agent positioning: `v1` lines align left, `v2` lines align right, and `v1000` plus background vocals stay centered. The previous, current, and next lines each use their own voice placement, independent of the lyrics-page setting toggle.
- Version code 286; no database schema change or data migration.

## 13.7.55

### 中文

- 修正 TV 更新日誌文字看不到的問題：更新日誌與下載進度文字未指定顏色，預設黑色在深色背景上無法閱讀；改為白色文字。
- 收緊數位相框操作列：圖示間距由 8dp 縮為 3dp，按鈕由 48dp 縮為 40dp（圖示本體維持 32dp），三種相框（手機／車機、TV、Drive）共用同一組基準；2X 縮放下按鈕仍有 80dp，觸控不受影響。
- 補上外觀設定「自動縮放上限」的中文：標題、說明與自動摘要在中文語系直接顯示本地中文字串，不需等待 Crowdin 翻譯；TV 相框設定同步支援中文。
- 版本 code 285；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed unreadable TV changelog text: changelog and download progress text used the default black color on the dark background; now shown in white.
- Tightened the photo frame control row: icon spacing reduced from 8dp to 3dp and buttons from 48dp to 40dp (glyphs stay 32dp), shared by all three frame variants (phone/head-unit, TV, Drive); buttons are still 80dp at 2x uiScale so touch is unaffected.
- Added Chinese for the appearance Auto scale limit: title, description and auto summary now show local Chinese strings in Chinese locales without waiting for Crowdin; the TV frame settings show Chinese too.
- Version code 285; no database schema change or data migration.

## 13.7.54

### 中文

- 修正 TV 授權登入後只同步到喜愛歌曲、歌單沒出現的問題：電視收到手機登入時立即把會話寫入記憶體的 YouTube 客戶端，再開始完整同步，不再因 DataStore 觀察者尚未更新而用舊授權去抓收藏歌單；登入後喜愛歌曲與收藏歌單都會同步。
- 修正中文語系播放／暫停按鈕顯示英文 Pause：上游 `R.string.pause` 只有英文、所有語言都缺翻譯，手機播放器與 TV 底部列都會中招；新增本地播放／暫停中文字串，中文直接顯示「播放」／「暫停」，其他語言維持上游行為，不需等待 Crowdin 翻譯。
- 版本 code 284；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed TV authorized login syncing liked songs but not playlists: the TV now applies the pushed session to the in-memory YouTube client before starting the full sync instead of racing the DataStore observers with stale auth; both liked songs and saved playlists sync after login.
- Fixed Play/Pause showing English Pause in Chinese locales: upstream `R.string.pause` is English-only across all locales, affecting both the phone player and the TV bottom bar. Local Play/Pause strings now show 播放/暫停 for Chinese while other locales keep upstream behavior without waiting for Crowdin.
- Version code 284; no database schema change or data migration.

## 13.7.53

### 中文

- 更新器下載支援斷點續傳：下載中斷（例如鎖屏後斷線、網速慢逾時）會保留已下載的部分，下次點下載自動從中斷處接續並重試，不需重頭開始；按鈕會顯示「繼續下載」並提示可接續。
- 補上更新頁缺失的繁中／簡中翻譯：下載更新、繼續下載、下載進度、下载完成提示、安裝更新、允許安裝未知應用說明與按鈕、下載失敗訊息；TV 端下載按鈕同步支援「繼續下載」。
- 版本 code 283；無資料庫 schema 變更，升級不需遷移資料。

### English

- Updater downloads now resume after interruption: an interrupted download (e.g. connection drop after screen lock or slow-network timeout) keeps the downloaded part, and the next tap resumes from where it stopped with retries instead of restarting. The button switches to Resume download with a hint that progress is kept.
- Fill in the missing Traditional/Simplified Chinese translations on the update screen: download, resume, progress, finished, install, allow-installs guidance and button, and the download-failure message; the TV download button also supports resume.
- Version code 283; no database schema change or data migration.

## 13.7.52

### 中文

- 修正 Release 版數位相框「歌詞簡轉繁」沒有轉換的問題：保留 opencc4j 反射建立的轉換器類別，避免 R8 壓縮造成轉換器初始化失敗；未使用的 Jieba 選用依賴也加入建置規則。Debug 與 Release 現在都能正常將簡體歌詞轉為台灣繁體中文。
- 版本 code 282；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed Release builds where the photo frame Traditional Chinese lyrics option did not convert Simplified lyrics: opencc4j classes created through reflection are now kept from R8 optimization so converter initialization succeeds, and its unused optional Jieba reference is handled in the build rules. Simplified lyrics now convert to Taiwan Traditional Chinese in both Debug and Release builds.
- Version code 282; no database schema change or data migration.

## 13.7.51

### 中文

- 手機版更新器支援 App 內下載安裝（FOSS 版）：設定 → 更新器的新版本區新增下載按鈕與進度條，下載完成可直接安裝，未允許安裝未知應用時導向系統設定；設定頁、帳號選單與更新通知的入口都改為開啟 App 內更新器，不再跳轉瀏覽器。
- 版本 code 281；無資料庫 schema 變更，升級不需遷移資料。

### English

- Phone updater now downloads and installs in-app (FOSS builds): the updater screen gains a download button with a progress bar, installs directly after download, and guides to system settings when installs from this app are not allowed yet. The settings, account menu, and notification entries now open the in-app updater instead of a browser.
- Version code 281; no database schema change or data migration.

## 13.7.50

### 中文

- TV 更新頁遙控器焦點修正：檢查／下載按鈕在任務執行中保持可聚焦，不再把焦點丟到側欄；檢查出新版本會自動把焦點移到下載按鈕，下載完成自動移到安裝（或開啟設定）按鈕，下載中焦點停在原按鈕顯示進度等待。
- 版本 code 280；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed TV update page remote focus: check/download buttons stay focusable while their operation runs instead of stranding focus onto the sidebar; focus now auto-moves to download when an update is found, to install (or open-settings) when the download finishes, and stays on the download button with progress while downloading.
- Version code 280; no database schema change or data migration.

## 13.7.49

### 中文

- TV 首頁、搜尋與歌單詳情頁的載入改為正確傳遞協程取消：快速連續搜尋或切換歌單時，被取代的舊請求不再回報假錯誤，也不再用過期的載入狀態覆蓋新請求；只有最新請求能更新畫面。
- 本機數位相框播放歷史改為最多保留 200 步（與 Drive 輪播一致）：長時間開啟相框不再無上限累積上一張／下一張紀錄，超過時丟棄最舊紀錄。
- 版本 code 279；無資料庫 schema 變更，升級不需遷移資料。

### English

- TV home, search, and playlist detail loading now propagate coroutine cancellation correctly: when searches or playlists are switched in quick succession, a superseded request no longer reports a stale failure or overwrites the replacement's loading state; only the latest request updates the UI.
- Local photo frame playback history is now capped at 200 steps (matching the Drive slideshow): leaving the frame open no longer accumulates previous/next records without bound, with the oldest records dropped past the cap.
- Version code 279; no database schema change or data migration.

## 13.7.48

### 中文

- 修正數位相框歌詞滑動時新舊動畫窗口共用最新當前句，導致焦點歌詞像固定不動的問題；改為各窗口使用自己的歌詞索引與內容，依顯示行數移動一行，並降低淡化速度、延長滑動時間。正常播放向上滾動，倒退時反向。
- 版本 code 278；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fixed photo frame lyric scrolling where both animation windows used the latest current line, making the focused lyric appear stationary. Each window now renders its own indexed lyric content, moves by one visible line, fades less quickly, and scrolls longer. Playback scrolls upward; backward seeking reverses the direction.
- Renamed the original Photo frame to Photo frame KTV and the GMS Drive frame 2 to Photo frame KTV 2; Traditional Chinese labels are now 相框KTV and 相框KTV2.
- Removed the KTV mode switch from frame settings and always use the KTV lyric source and renderer. New defaults for Show lyrics and Convert lyrics to Traditional Chinese are enabled, and their supporting descriptions have been removed. Existing saved Show lyrics and conversion choices are preserved.
- Version code 278; no database schema change or data migration.

## 13.7.47

### 中文

- 數位相框底部歌詞換行改為輕量滑動過渡（手機、TV、相框 2 共用）：正常播放時新詞由下方滑入、舊詞向上滑出並保留原本淡入淡出，回播倒退時方向相反；仍維持前一句／當前句／後一句三行顯示與 KTV 逐字效果。
- 版本 code 277；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame bottom lyrics now use a lightweight slide transition (shared by phone, TV, and frame 2): new lines slide in from below and old lines slide out upward during normal playback, reversed when seeking backward, while keeping the existing fade and the previous/current/next three-line layout with the KTV word-by-word effect.
- Version code 277; no database schema change or data migration.

## 13.7.46

### 中文

- 手機版數位相框設定的底部「完成」改為相框 2 同款的顯眼填滿按鈕並固定在底部：設定本來就是即時儲存，按鈕只負責關閉，改後不用滑到底也看得到。TV 版維持右上關閉鈕，不另加底部按鈕。
- 版本 code 276；無資料庫 schema 變更，升級不需遷移資料。

### English

- The phone photo frame settings Done button now uses the same prominent filled style as Frame 2 and stays pinned at the bottom: settings already save instantly and the button only closes the sheet, so it is visible without scrolling to the end. The TV version keeps its top-right close button with no bottom button added.
- Version code 276; no database schema change or data migration.

## 13.7.45

### 中文

- 數位相框「顯示」設定新增「歌詞簡轉繁」（手機、TV、相框 2 共用）：開啟後以離線 opencc4j 字典將簡體中文相框歌詞轉為台灣繁體中文，不需網路與 API key；歌詞載入完成（含重新選擇歌詞）後，有至少 2 個簡體特徵字且多於繁體特徵字才轉換，其他語言保持不變。只替換顯示文字並保留時間軸與逐字時間，KTV 逐字掃光不受影響，原始歌詞仍存於資料庫，關閉即還原。
- 版本 code 275；無資料庫 schema 變更，升級不需遷移資料。

### English

- Photo frame Display settings gain a Traditional Chinese lyrics option (shared by phone, TV, and frame 2): when enabled, Simplified Chinese frame lyrics are converted offline to Taiwan Traditional Chinese via the opencc4j dictionary with no network or API key needed. After lyrics finish loading (including reselected lyrics), conversion only runs when at least 2 Simplified-specific characters are found and they outnumber Traditional-specific ones; other languages are untouched. Only display text is replaced while timestamps and word timings are preserved, so the KTV sweep keeps working; the original lyrics stay in the database and turning the option off restores them.
- Version code 275; no database schema change or data migration.

## 13.7.44

### 中文

- TV 登入 QR 改為中英雙語說明頁並附「用 App 繼續」按鈕：掃碼後點按鈕即跳回手機 App 並自動填入電視網址，只需再輸入 6 位數配對碼；手機未登入時授權頁直接提供前往登入按鈕。
- 版本 code 274；無資料庫 schema 變更，升級不需遷移資料。

### English

- The TV login QR now opens a bilingual page with a continue-in-app button: tapping it jumps back to the phone app with the TV address prefilled so only the 6-digit code needs typing. The authorize screen offers a go-to-login button when the phone is not logged in.
- Version code 274; no database schema change or data migration.

## 13.7.43

### 中文

- 修正歌詞選單無網路提示的 Compose lint 錯誤（改用 `stringResource` 讀取字串），Foss Release CI 的 `lintFossRelease` 可重新通過；無功能與顯示變更。
- 版本 code 273；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix the Compose lint error for the lyrics menu offline toast (read the string via `stringResource`), so Foss Release CI `lintFossRelease` passes again; no functional or UI change.
- Version code 273; no database schema change or data migration.

## 13.7.42

### 中文

- Paxsenix 歌詞來源改回預設開啟；LyricsPlus 的程式預設與設定頁不一致（設定顯示開、實際抓取為關）一併修正為預設開啟。LrcLib 維持預設關閉；曾手動關閉者不受影響。
- 數位相框「顯示」設定新增 KTV 模式（手機、TV、相框 2 共用）：開啟後相框歌詞只向 LyricsPlus 與 Paxsenix 抓取逐字歌詞（忽略啟用開關），庫存的行級歌詞會強制重抓，都抓不到才退回一般順序的行級歌詞；手動挑選（含手機歌詞選單與文字編輯）的歌詞會做標記，自動重抓不再覆寫。
- 歌詞一律走 KTV 引擎：無逐字時間的來源改為整句點亮（不再用假逐字動畫），相框當句同步改用同一引擎，未唱部分以 45% 顯示以突顯掃描效果，前後句維持 40% 透明度的三句顯示。
- 新增的 KTV 開關與 TV 授權相關字串同步附上繁中對照，中文語系直接顯示中文，不需等待 Crowdin 翻譯。
- 版本 code 272；無資料庫 schema 變更，升級不需遷移資料。

### English

- Paxsenix lyrics is enabled by default again; LyricsPlus had mismatched defaults (settings showed on while fetching treated it as off) and is now default-on in both. LrcLib stays default-off; users who explicitly disabled a provider are unaffected.
- Photo frame Display settings gain a KTV mode (shared by phone, TV, and frame 2): frame lyrics are fetched only from LyricsPlus and Paxsenix for word-synced lyrics (enable switches ignored); cached line-level lyrics are refetched, falling back to the regular order line-level lyrics when neither has word timing. Manually picked lyrics (frame picker, phone menu, and text edits) are marked so auto-refetch never overwrites them.
- Lyrics always render with the KTV engine: sources without word timings light the whole line at once instead of guessed per-word animation, and the frame's current line uses the same engine with the unsung part dimmed to 45% so the sweep stays visible, while the surrounding lines keep the 40% dimmed three-line layout.
- New KTV and TV authorization strings ship with Traditional Chinese alongside English so Chinese locales show translated text without waiting for Crowdin.
- Version code 272; no database schema change or data migration.

## 13.7.41

### 中文

- Google TV 新增側欄「帳號」頁：未登入時顯示 QR code、電視網址與 6 位數配對碼，手機在同一 Wi-Fi 下開啟帳號選單 →「授權 TV 登入」，輸入網址與配對碼即可把手機登入推送到電視，不需在電視上輸入 email 與密碼；登入成功後自動同步 YouTube 收藏與歌單，已登入時可手動立即同步或登出。FOSS 與 GMS 皆可使用，不需 Google Play 服務。
- 區網授權接收服務只在 TV 帳號頁開啟時運作，配對碼單次有效、錯誤太多次即鎖定，登入資料只寫入本機 DataStore，不上傳雲端中轉。
- 版本 code 271；無資料庫 schema 變更，升級不需遷移資料。

### English

- Google TV gains an Account page in the sidebar: while logged out it shows a QR code, the TV address, and a 6-digit pairing code. On the same Wi-Fi, open the phone account menu → Authorize TV login, enter the address and code, and the phone pushes its login to the TV — no email/password typing on the TV. The library syncs from YouTube automatically after authorization; manual sync and logout are available once logged in. Works on both FOSS and GMS with no Google Play services required.
- The LAN authorization receiver only runs while the TV Account page is open; each pairing code is single-use and the receiver locks after too many wrong attempts. Credentials are only written to the local DataStore with no cloud relay.
- Version code 271; no database schema change or data migration.

## 13.7.40

### 中文

- 歌詞選單的搜尋改為「更換歌詞來源」：點一下就用目前歌曲直接查全部已啟用的來源並列出候選，選取即覆寫；原輸入歌名／歌手保留為結果清單內的實心「調整搜尋關鍵字」按鈕，髒標題時可手動修正再查。
- 數位相框資訊列的時鐘、歌名與歌手改為單行垂直置中（歌名真的放不下被省略時才隱藏歌手，優先顯示完整歌名），並去除字體內距與固定行高，混合字級視覺重心齊平。
- 手機數位相框、TV 數位相框與數位相框 2 的操作列新增歌詞圖示，可直接開啟更換歌詞來源（TV 可用遙控器操作）；選取的歌詞會存檔，之後播放同一首歌維持使用。
- 版本 code 270；無資料庫 schema 變更，升級不需遷移資料。

### English

- The lyrics menu search is now "Switch lyrics source": one tap searches all enabled providers with the current track and lists the candidates; picking one overwrites the saved lyrics. The title/artist inputs remain as "Adjust search keywords" inside the results for dirty YouTube titles.
- Vertically center the single-line photo frame info row (clock, song title, artist; the artist is hidden only when the title itself is ellipsized so the full title shows first) and trim font padding and fixed line heights so mixed sizes share one visual center.
- Add a lyrics icon to the control rows of the phone photo frame, the TV photo frame, and photo frame 2 for quick lyrics source switching (remote-friendly on TV with a visible focus ring); the picked lyrics are saved so later playback of the same track keeps using them.
- Version code 270; no database schema change or data migration.

## 13.7.39

### 中文

- 數位相框的歌詞改為像歌詞頁一樣同時顯示前一句、目前句及後一句，前後句以 40% 透明度顯示，行距收緊更緊湊，避免遮住照片。
- 版本 code 269；無資料庫 schema 變更，升級不需遷移資料。

### English

- Show the previous, current, and next lyric lines together in the photo frame like the lyrics page, with the surrounding lines at 40% opacity and tighter line spacing to keep the photo visible.
- Version code 269; no database schema change or data migration.

## 13.7.38

### 中文

- TV 首頁現在會顯示歌單區塊（例如 Featured playlists for you），不再只收歌曲；點歌單可開啟詳情頁，查看歌曲、全部播放或收藏。
- TV 新增側欄「收藏」頁：上半為喜愛歌曲（可取消愛心、全部播放），下半為收藏的歌單（可取消收藏、點播）。
- TV 歌曲列新增愛心與加入歌單按鈕；加入歌單可在既有可編輯歌單中選擇，也可直接新增本地歌單並加入。
- TV 歌單詳情頁提供全部播放與收藏；可編輯的本地歌單可移除歌曲與刪除歌單（同步時一併處理 YouTube 端）。
- TV 數位相框播放時保持螢幕開啟，長時間輪播不再被 Google TV 螢幕保護程式打斷；離開相框後恢復原本的旗標狀態。
- TV 數位相框設定「顯示」頁新增自動縮放上限（1x–3x，預設 2x），與手機版設定 → 外觀共用同一設定，遙控器可直接切換，即時生效。
- 版本 code 268；無資料庫 schema 變更，升級不需遷移資料。

### English

- The TV Home now shows playlist sections (e.g. Featured playlists for you) instead of songs only; opening a playlist shows its songs with Play all and Save.
- The TV sidebar gains a Library page: liked songs on top (unlike, play all) and saved playlists below (unsave, open and play).
- TV song rows gain like and add-to-playlist buttons; the picker lists editable playlists and can create a new local playlist inline.
- The TV playlist detail page offers Play all and Save; editable local playlists support removing songs and deleting the playlist (including the YouTube side when synced).
- Keep the screen on while the TV photo frame is playing so long slideshows are no longer interrupted by the Google TV screensaver; the previous flag state is restored on exit.
- Add the auto scale limit (1x–3x, default 2x) to the TV photo frame Display settings, sharing the same setting as Appearance on phones and adjustable with the remote; changes apply immediately.
- Version code 268; no database schema change or data migration.

## 13.7.34

### 中文

- 歌詞提供者選擇中，第一項 LrcLib 與第四項 Paxsenix 預設改為關閉；已儲存的開關不受影響，新安裝或未設定過的使用者才會看到關閉狀態。
- 版本 code 264；無資料庫 schema 變更，升級不需遷移資料。

### English

- Change the defaults in lyrics provider selection so the first item LrcLib and the fourth item Paxsenix start disabled; saved toggles are unaffected and only fresh installs or never-configured users see the off state.
- Version code 264; no database schema change or data migration.

## 13.7.33

### 中文

- TV 左側選單與相框設定標題的「數位相框 1」改為「數位相框」，不再標示編號。功能與路由不變。
- 移除 TV 相框操作列中重複的選擇圖片圖示，選圖功能保留在齒輪設定的「本地照片」頁。
- 版本 code 263；無資料庫 schema 變更，升級不需遷移資料。

### English

- Drop the number from the TV sidebar entry and photo frame settings title, which now read "Photo frame". The feature and route are unchanged.
- Remove the duplicate photo picker icon from the TV frame control row; photo selection remains on the Local photos page in settings.
- Version code 263; no database schema change or data migration.

## 13.7.32

### 中文

- 修正車機短邊約 720dp 時自動縮放停在 2x，導致選擇 2.5x／3x 沒有尺寸變化；改為從 360dp 的 1x 漸進縮放，至 720dp 達到所選上限。上限恢復為 3x，預設 2x；舊設定若超過新上限，會回到 2x。
- 明確分組相框資訊列與操作列，將兩列間距縮至原本約三分之一，並把操作圖示上移以消除觸控按鈕內造成的視覺空隙；48dp 觸控區不變。
- 版本 code 262；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix auto scaling stopping at 2x on a roughly 720dp-short-edge head unit, where selecting 2.5x or 3x made no size difference. Scale now interpolates from 1x at 360dp to the selected limit at 720dp; the limit is restored to 3x and defaults to 2x. Saved values above the restored limit fall back to 2x.
- Explicitly group the photo-frame information and control rows, reduce their gap to about one third, and lift the control icons to remove the apparent whitespace inside the touch buttons. The 48dp touch targets are unchanged.
- Version code 262; no database schema change or data migration.

## 13.7.31

### 中文

- 修正 TV 版啟動即崩潰：更新流程把含格式佔位符的字串（`failed_to_check_updates`、`tv_update_downloading`、`tv_update_failed`）當成純文字讀取，Android 會因此拋出 `MissingFormatArgumentException`。改為顯示訊息時才帶參數格式化。
- 新增格式化字串的回歸測試，避免同類問題再次發生。
- 版本 code 261；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix a crash on every TV launch: the update flow read the format strings `failed_to_check_updates`, `tv_update_downloading` and `tv_update_failed` without their arguments, which throws MissingFormatArgumentException on Android. Those messages are now formatted with their arguments when they are shown.
- Add a regression test that formats those strings with arguments.
- Version code 261; no database schema change or data migration.

## 13.7.30

### 中文

- 自動縮放上限由 1x-3x 改為 1x-5x（預設 5x），大螢幕可進一步放大迷你播放器與相框文字。
- 縮減數位相框資訊列與控制列之間的行距，讓兩行讀起來是一個整體控制層。
- 版本 code 260；無資料庫 schema 變更，升級不需遷移資料。

### English

- Raise the auto scale limit from 1x-3x to 1x-5x (default 5x) so MiniPlayer and photo frame text can grow further on large displays.
- Reduce the gap between the photo frame information row and the control row so both read as one overlay.
- Version code 260; no database schema change or data migration.

## 13.7.29

### 中文

- TV 新增完整 App 內更新功能（僅 FOSS 建置）：啟動時自動檢查 GitHub Releases，有新版本時首頁顯示橫幅；側欄「更新」頁可用遙控器檢查、手動下載 APK（附進度條）、開啟系統安裝器安裝，並在缺少安裝未知應用權限時引導至系統設定開啟，介面含繁體中文。手機版維持原有瀏覽器下載流程。
- 版本 code 259；無資料庫 schema 變更，升級不需遷移資料。

### English

- Add full in-app updating on TV (FOSS builds only): automatic GitHub Releases check on launch with a HOME banner when an update is available; the sidebar Update page checks, downloads the APK with progress, and opens the system installer from the remote, guiding the user to the install-unknown-apps setting when the permission is missing; the interface includes Traditional Chinese. The phone flow still downloads via browser.
- Version code 259; no database schema change or data migration.

## 13.7.28

### 中文

- 修正 1 倍基準定義：相框時鐘／歌名／歌手／歌詞改以 Material 標準字級為 1 倍（手機時鐘 32sp、歌名 22sp、歌手 16sp、歌詞 22sp），先前為標準字級的 2 倍，手機上偏大；車機 1280×720 仍依短邊得 2 倍。
- 移除播放島橫向額外的 2 倍方位基準，橫向與直向同尺寸，1 倍即為上游的 64dp 版面。
- 版本 code 258；無資料庫 schema 變更，升級不需遷移資料。

### English

- Fix the 1x baseline definition: photo frame clock, song title, artist and lyric text now use the stock Material typography as 1x (phone clock 32sp, title 22sp, artist 16sp, lyric 22sp) instead of twice that size, which was too large on phones; a 1280x720 head unit still reports 2x from its short edge.
- Remove the MiniPlayer's separate 2x landscape baseline so landscape and portrait share one size and 1x matches the upstream 64dp layout.
- Version code 258; no database schema change or data migration.

## 13.7.27

### 中文

- 外觀設定新增自動縮放上限（1x–3x 可調，預設 3x），迷你播放器與數位相框文字依螢幕短邊在手機基準與上限之間縮放，即時生效免重啟。
- 版本 code 257；無資料庫 schema 變更，升級不需遷移資料。

### English

- Add an adjustable auto scale limit (1x–3x, default 3x) under Appearance; MiniPlayer and photo frame text scale with the screen short edge between the phone baseline and that cap. Changes apply immediately without restart.
- Version code 257; no database schema change or data migration.

## 13.7.26

### 中文

- 迷你播放器與數位相框（時鐘／歌名／歌手／歌詞）以 Material 標準字級為 1 倍基準，依螢幕短邊最多放大至 3 倍；迷你播放器橫向與直向同尺寸，不再另加 2 倍方位基準。大螢幕長文字可縮回手機基準大小，仍放不下才以省略號結尾，不會縮小於手機基準。
- 修正相框文字放大後行高未跟著調整，導致字被上下裁切或歌詞兩行重疊。
- 版本 code 256；無資料庫 schema 變更，升級不需遷移資料。

### English

- Scale MiniPlayer and photo frame text (clock/song/artist/lyrics) from the stock Material typography size as a 1x baseline to at most 3x by the screen's short edge. The MiniPlayer no longer adds a separate 2x landscape baseline, so landscape and portrait share one size. On large screens, overlong text may shrink back to the phone baseline before ellipsizing, but never below it.
- Fix scaled photo frame text keeping its original line height, which clipped single lines and overlapped the two-line lyric.
- Version code 256; no database schema change or data migration.

## 13.7.25

### 中文

- 數位相框新增方向適配拼圖：橫式螢幕遇到直式照片時左右並排兩張，直式螢幕遇到橫式照片時上下堆疊兩張；兩張共用同一輪播間隔一起切換。湊不到同方向的第二張時退回單張顯示，並沿用完整顯示／裁切填滿設定。適用相框 1（手機／車機／TV）與相框 2 本機來源；Drive 雲端輪播維持單張。
- 版本 code 255；無資料庫 schema 變更，升級不需遷移資料。

### English

- Add orientation-aware pairing to Photo frame: landscape screens show two portrait photos side by side, and portrait screens stack two landscape photos, with each pair sharing one slideshow interval. When no same-orientation partner is available, it falls back to a single photo following the fit/crop setting. Applies to Photo frame 1 (phone/head-unit/TV) and Photo frame 2 local sources; Drive cloud playback stays single-photo.
- Version code 255; no database schema change or data migration.

## 13.7.24

### 中文

- TV 數位相框 1 設定的本地照片、手機傳送與顯示選項改為只切換設定內容；按播放按鈕才切換輪播來源並關閉設定。移除與側邊選項或操作按鈕重複的標題。
- 手機／車機相框 1 將本機與 USB 照片清單和手機傳入副本分開顯示，並明確區分「清空相框全部照片」與「清空手機傳入照片」。
- 版本 code 254；無資料庫 schema 變更，升級不需遷移資料。

### English

- Make TV Photo frame 1 settings navigation show each control page without changing the slideshow source. The Play buttons now select their respective source and close settings. Remove headings repeated by navigation items or action buttons.
- Separate local/USB selections from received-photo counts in phone and head-unit Photo frame 1 settings, with distinct Clear all frame photos and Clear photos sent from phone actions.
- Version code 254; no database schema change or data migration.

## 13.7.23

### 中文

- 數位相框 1（手機／車機）、TV 版相框 1 與數位相框 2 新增歌詞圖層。開啟相框設定中的「顯示歌詞」後，畫面最下方會跟隨目前播放位置的歌詞行，最多一至兩行，超過以省略號截斷，切歌時淡入淡出。歌詞無時間軸時不顯示，以免出現不會變動的文字。
- 歌詞圖層僅在相框可見時運作，並沿用歌曲的歌詞時間偏移；歌詞尚未下載時會自動向已啟用的來源取得一次並快取。
- 版本 code 253；無資料庫 schema 變更，升級不需遷移資料。歌詞預設關閉，既有使用者不需變更設定。

### English

- Add a lyric layer to phone and head-unit Photo frame 1, the TV Photo frame 1, and Photo frame 2. Turn on Show lyrics in the frame settings to follow the current lyric line along the bottom edge, kept to one or two lines with an ellipsis for longer text and a fade between lines as the track changes. Lyrics without time tags are not drawn, so the layer never shows a line that will not move.
- The lyric layer runs only while the frame is visible, honours the song's lyric offset, and fetches lyrics once through the enabled providers when the current track has none cached.
- Version code 253; no database schema change or data migration. Lyrics are off by default, so existing users need no setting changes.

## 13.7.22

### 中文

- 手機與車機的數位相框 1 設定新增 QR code 與區網傳照；車機可連上傳送手機的熱點，不需 USB、配對碼或雲端中轉。手機先壓縮照片，接收副本會累加並可獨立清除，不影響本機、USB 或手機原檔；接收服務僅在傳送設定開啟且 App 位於前景時運作。
- 版本 code 252；無資料庫 schema 變更，升級不需遷移資料。TV 相框 1 與手機／車機相框 2 的原有來源及 Google Drive 授權流程維持不變。

### English

- Add QR code and direct local-network photo transfer to phone and head-unit Photo frame 1 settings. A head unit may join the sending phone's hotspot; no USB drive, pairing code, or cloud relay is needed. The phone compresses photos before transfer. Received copies accumulate and can be cleared separately without changing local, USB, or phone originals. The receiver runs only while transfer settings are open and the app is in the foreground.
- Version code 252; no database schema change or data migration. Existing TV Photo frame 1 sources and phone/head-unit Photo frame 2 Google Drive authorization remain unchanged.

## 13.7.21

### 中文

- TV 選單改用「數位相框 1」，包含遙控器操作、本地／USB 照片、固定設定視窗與同 Wi-Fi 手機傳照。FOSS 與 GMS TV 均可使用，不需要 TV Google OAuth。
- TV 首次開啟相框 1 時，會將先前 TV 相框 2 已選的本地照片與手機傳入副本匯入相框 1；來源與照片原檔保留。相框 2 恢復為手機／車機原有的本地與 Google Drive OAuth 流程。
- 版本 code 251；無資料庫 schema 變更。升級後如曾在 TV 相框 2 選照，請開啟 TV 相框 1 完成一次匯入；FOSS 與 GMS 仍是分開安裝的 App，資料不跨版本複製。

### English

- Move the TV frame to Photo frame 1, including remote controls, local/USB photos, a fixed settings dialog, and direct same-Wi-Fi transfer from a phone. Both FOSS and GMS TV builds include it without TV Google OAuth.
- On first launch of TV Photo frame 1, import previously selected local photos and phone-sent copies from the TV's Photo frame 2 catalog while preserving original sources and files. Restore Photo frame 2 to its phone/head-unit local and Google Drive OAuth flow.
- Version code 251; no database schema change. Open TV Photo frame 1 once after upgrading to import prior TV selections. FOSS and GMS remain separate installations and do not transfer data between variants.

## 13.7.20

### 中文

- TV 本地照片頁在內部儲存空間沒有可讀取的已索引照片時，清楚說明儲存空間已偵測到，並提示檢查完整照片授權或等候媒體掃描；不再錯誤要求重插 USB。
- 版本 code 250；無資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Clarify that the TV's internal storage is detected when its local photo gallery has no accessible indexed images; suggest checking full photo access or waiting for media scanning instead of incorrectly asking to reconnect a USB drive.
- Version code 250; no database schema change or upgrade migration is required.

## 13.7.19

### 中文

- TV 左側選單將「停止並退出」固定在底部，避免小尺寸電視上被壓縮到看不見。
- TV 數位相框傳送設定在網址上方顯示可掃描的 QR code；手機網頁不再要求六位數配對碼。接收服務仍只在設定開啟時監聽區域網路，並限制同源請求與照片大小。
- TV 相框設定改用位置固定的視窗，來源選單與可捲動內容分開，避免遙控器操作時整個浮窗上下移動；手機與車機的底部設定頁維持原樣。
- 版本 code 249；無資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Keep Stop and exit fully visible at the bottom of the TV sidebar on shorter displays.
- Show a scannable QR code above the TV photo sender address and remove the six-digit code from the phone page. The receiver still runs only while the settings are open and restricts requests to the same origin and small images.
- Use a fixed TV photo settings dialog with separate source navigation and scrollable content so remote navigation does not move the whole panel. Phone and head-unit bottom sheets are unchanged.
- Version code 249; no database schema change or upgrade migration is required.

## 13.7.18

### 中文

- TV 數位相框改由電視在區域網路提供選檔網頁；手機開啟電視網址、輸入六位數配對碼，從本機或系統檔案選擇器可見的雲端來源選照片，縮至最長邊 1920 像素並壓縮後直接傳到電視。照片會累加，TV 可播放或清空手機傳入的副本，原檔不受影響。
- TV 配對接收服務僅在相框配對設定開啟時運作，不需 TV Google OAuth、外部網站或照片雲端中轉；原有手機與車機的 Google Drive 資料夾授權和輪播維持原流程。
- TV 相框操作列的隱藏控制改為與其他操作一致的全螢幕圖示按鈕，保留遙控器焦點外框與方向鍵叫回控制列的操作。
- 版本 code 248；無資料庫 schema 變更，升級不需遷移資料或設定。

### English

- The TV photo frame now serves a local picker page. A phone opens the TV address, enters a six-digit pairing code, and selects photos from local storage or a cloud provider available in the system file picker. It resizes them to at most 1920 pixels on the longest edge and compresses them before direct transfer. Photos accumulate; the TV can play or clear received copies without changing originals.
- The TV receiver runs only while pairing settings are open and needs no TV Google OAuth, external website, or photo cloud relay. Existing phone and head-unit Drive folder authorization and slideshow remain unchanged.
- The TV frame's Hide controls action now uses a fullscreen icon button consistent with the other controls, retaining remote focus styling and D-pad reveal behavior.
- Version code 248; no database schema change or data/settings migration is required.

## 13.7.17

### 中文

- 修正 Google TV／Android TV 本地照片瀏覽器在尚未授權時沒有初始遙控器焦點、無法明確選擇「允許存取」的問題；授權後焦點會移到瀏覽器工具列。
- 相框設定與本地照片瀏覽器的授權、導覽、相簿與照片相關按鈕增加清楚的 TV 焦點外框；手機與車機觸控外觀維持不變。
- 版本 code 247；無資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Fix missing initial remote focus on Allow access in the Google TV and Android TV local photo browser; move focus to the browser toolbar after permission is granted.
- Add clear TV focus outlines to frame settings, permission, navigation, album, and photo browser controls while leaving phone and head-unit touch styling unchanged.
- Version code 247; no database schema change or data/settings migration is required.

## 13.7.16

### 中文

- 修正 Google TV／Android TV 首頁分類標題在部分電視的動態色盤上與背景近乎同色的問題，改用 TV 專用高對比深色主題。
- TV 左側導覽改為等寬、靠左對齊的選項，提供一致的圖示、選取與遙控器焦點狀態，退出選項置於底部。
- 首頁歌曲快選與線上推薦每類顯示最多 6 首，線上最多呈現 4 個分類，讓分類標題更快出現；標題缺漏時顯示「推薦歌曲」。
- 版本 code 246；無資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Fix TV Home section headings blending into the background on some TVs by using a dedicated high contrast dark theme for Google TV and Android TV.
- Replace the TV side menu with equal width, left aligned rows and consistent icons, selection, and remote focus states; place Exit at the bottom.
- Show up to six quick picks and six songs per online section, with up to four online sections, so category headings appear sooner; use Recommended songs when a section has no title.
- Version code 246; no database schema change or data/settings migration is required.

## 13.7.15

### 中文

- 修正 Android TV 首次從一般啟動圖示進入時可能開啟觸控版的問題；僅在 TV 裝置導向專用畫面，手機與 Android 車機的觸控流程維持不變。
- 修正 TV 播放佇列使用不支援儲存的列表鍵而造成的崩潰。
- GMS TV 左側選單新增「數位相框 2」，沿用既有本機照片、Google Drive 來源與快取，並提供遙控器焦點提示以操作相框控制、來源及設定。
- TV 相框保留半透明時鐘、歌曲資訊與控制列；可用遙控器隱藏及叫回控制列，返回鍵依序關閉設定、恢復控制列與返回首頁。
- TV 首頁依 YouTube Music 原本的區塊標題分類顯示線上歌曲，歌曲快選標示資料來源；首頁、搜尋、播放佇列與底部目前播放資訊增加封面。
- TV 左側選單新增「停止播放並退出」，會停止本機與投放播放並結束播放服務；一般返回仍可保留背景播放。
- 版本 code 245；沒有資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Route the standard launcher entry to the dedicated interface on Android TV from the first launch. The phone and Android head-unit touch flow stays unchanged.
- Fix the TV queue crash caused by a list key that Compose cannot save.
- Add Photo frame 2 to the GMS TV menu, reusing saved local photos, Google Drive sources, and cache, with remote focus indicators for frame controls, sources, and settings.
- Retain the translucent clock, song information, and controls in the TV frame; use the remote to hide or reveal controls, and Back to close settings, reveal controls, then return Home.
- Group online TV Home songs by their original YouTube Music section titles and label the quick picks source; add cover art to Home, search, queue, and the bottom now-playing area.
- Add Stop and exit to the TV menu to end local or Cast playback and stop the playback service; ordinary Back still allows background playback.
- Version code 245; no database schema change or data/settings migration is required.

## 13.7.14

### 中文

- 新增 Android TV 專用啟動入口與遙控器介面，可用方向鍵、確認鍵與返回鍵瀏覽首頁歌曲、搜尋歌曲、控制上一首／播放暫停／下一首，以及查看與選播佇列。電視版會沿用既有播放服務與資料，初版不包含設定頁面。
- 原有 MainActivity 與 Android 車機觸控流程維持不變。版本 code 244；沒有資料庫 schema 變更，升級不需遷移資料或設定。

### English

- Add a dedicated Android TV launcher and remote interface for browsing Home songs, searching songs, controlling previous/play-pause/next, and viewing or playing the queue with the D-pad, Select, and Back. The TV interface shares the existing playback service and data; settings are outside this first version.
- Keep the existing MainActivity and Android head-unit touch flow unchanged. Version code 244; there is no database schema change or data/settings migration.

## 13.7.13

### 中文

- 修正歌單播到盡頭後推薦佇列可能重複舊歌曲與順序的問題：隨機挑選尚未使用的 YouTube 歌曲作為新電台來源，最多嘗試三個來源，並排除既有佇列、不同影片 ID 的同名同歌手歌曲，以及同一批回應中的重複歌曲；新推薦歌曲會打散順序。原歌單分頁維持既有順序。
- 歌單畫面與播放器遇到重複的續頁代碼時會停止該分頁，避免反覆載入同一頁。找不到新推薦時不會接上舊清單，可在播放佇列手動重試。版本 code 243，無資料庫 schema 變更；升級後原有歌單與設定不需轉換。

### English

- Fix repeated songs and ordering after a playlist ends: choose unused YouTube song seeds at random, try up to three radio seeds, and exclude songs already queued, matching title and artist under a different video ID, and duplicates within one response. Shuffle fresh radio additions while preserving the original playlist page order.
- Stop repeated continuation tokens on the playlist screen and in playback so the same page is not fetched indefinitely. When no fresh recommendations are available, the old list is not appended; manual retry remains available in the queue. Version code 243; no database schema change or migration of existing playlists or settings is needed.

## 13.7.12

### 中文

- GMS「數位相框 2」進入 Drive 來源時，先由持久化快取索引隨機檢查最多 5 張仍存在且可解碼的圖片並立即播放，再於背景擴充為全部有效快取，同時進行 OAuth、帳戶確認與雲端資料夾清單更新；有已建立索引的快取時，不再因地下室斷網或驗證等待而只顯示黑畫面。
- 雲端更新成功時保留目前畫面並無縫換成最新清單，先準備目前照片與接下來 4 張隨機照片，所有讀取都先查共用磁碟快取，只下載缺少或版本已變更的圖片。OAuth、授權或網路失敗會在操作列下方顯示穩定錯誤碼，離線隨機輪播仍持續涵蓋全部有效快取；快取容量為 0 或尚無快取時才等待網路。版本 code 242，無資料庫 schema 變更。
- 從舊版升級後，既有圖片二進位快取因舊格式沒有可離線反查的檔案 metadata，需至少成功更新一次保存的 Drive 資料夾；更新會在背景比對最新 metadata、建立離線索引且不重複下載已有圖片。此後才能在完全離線啟動時列出這些舊快取。

### English

- When Photo frame 2 opens a saved Drive source, it validates up to five randomized images from a persistent cache index and starts them immediately, expands to the complete intact cache in the background, and runs OAuth, account checks, and cloud-folder metadata refresh concurrently. With indexed cached photos available, entering a basement or waiting on authorization no longer leaves only a black frame.
- A successful cloud refresh preserves the visible frame while adopting the latest list, seeds the current photo plus four randomized upcoming photos, and checks the shared disk cache before downloading only missing or changed images. OAuth, authorization, and network failures show a stable error code below the controls while the complete valid cache keeps rotating offline; only a disabled or empty cache waits for the network. Version code 242; no database schema change.
- After upgrading, existing image binaries from older versions require one successful refresh of the saved Drive folder because the old cache format has no file metadata that can be enumerated offline. The refresh matches current metadata and builds the offline index in the background without redownloading existing images; those older entries can then be listed on a fully offline launch.

## 13.7.11

### 中文

- FOSS 維持套件識別碼 `com.jajafu.musiccabin`，GMS 改為 `com.jajafu.musiccabin.gms` 並顯示為「MusicCabin GMS」，使兩個 Release 版可同時安裝；Debug 分別使用 `.debug` 與 `.gms.debug`。靜態搜尋／音樂庫捷徑及依 application ID 產生的 Provider、辨識 action 會正確指向各自 variant。
- GMS 關閉只提供 FOSS APK 的 GitHub updater，維持本機手動安裝；GitHub Foss workflow 仍為手動觸發且建置流程不變。既有 GMS 安裝不會自動移轉設定、登入、下載或資料庫；Google Drive 必須以新 GMS package 與實際簽章 SHA-1 另建 Android OAuth client。兩版共用的網頁連結及 Discord callback 仍可能顯示 App 選擇器。版本 code 241，無資料庫 schema 變更。

### English

- FOSS keeps the `com.jajafu.musiccabin` package ID, while GMS moves to `com.jajafu.musiccabin.gms` and is labeled `MusicCabin GMS`, allowing both Release variants to be installed together; Debug uses `.debug` and `.gms.debug`, respectively. Static search/library shortcuts and application-ID-derived providers and recognition actions now target the correct variant.
- GMS disables the GitHub updater because the repository publishes only a FOSS APK and remains manually installed; the manually triggered GitHub Foss workflow is unchanged. Existing GMS settings, login, downloads, and database do not migrate automatically, and Google Drive requires a separate Android OAuth client for the new GMS package plus its actual signing SHA-1. Shared web links and the Discord callback may still show an app chooser. Version code 241; no database schema change.

## 13.7.10

### 中文

- 主選單在相框 2 可用時僅顯示相框 2，從五項回到四項；相框 1 的畫面、路由、設定與照片資料完整保留。不提供相框 2 的建置仍顯示原相框。
- 整理相框 2 齒輪設定：等寬照片來源卡片、統一圓角與間距、固定標題／完成按鈕、整齊的相簿及已選照片列表、附圖示的顯示開關及醒目的間隔數值。連線權限與圖片格式／快取說明可展開閱讀，首次連接前仍顯示唯讀授權範圍；照片與音樂播放流程維持不變。版本 code 240。
- 本機 Release 簽章可改由已忽略版控的根目錄 `keystore.properties` 提供 keystore 路徑、store 密碼、key alias 與 key 密碼；CI 環境變數仍具優先權，GitHub Foss workflow 的簽章方式不變。

### English

- When Photo frame 2 is available, the main menu shows only that frame, returning from five items to four. Photo frame 1 retains its screen, route, settings, and photo data; builds without Photo frame 2 keep the original menu entry.
- Refine the Photo frame 2 gear panel with equal-width source cards, consistent rounded groups and spacing, a fixed header and Done button, aligned folder and selected-photo lists, display icons, and a highlighted interval value. Connection permissions and image format/cache details can expand on demand, while the read-only scope remains visible before connecting. Photo and music playback behavior is unchanged. Version code 240.
- Local Release signing can now read the keystore path, store password, key alias, and key password from a root `keystore.properties` file that is ignored by version control. CI environment variables still take precedence, so the GitHub Foss workflow signing path is unchanged.

## 13.7.9

### 中文

- 修復通知欄與其他以 `Uri` 載入封面的位置仍顯示空白：縮圖降級重試同時支援字串與 `Uri` 請求，404 時自動逐級改用低解析度縮圖。

### English

- Fix blank covers on the notification shade and other surfaces that load artwork as a `Uri`: the thumbnail downgrade retry now handles both string and `Uri` requests, stepping down resolutions on 404.

## 13.7.8

### 中文

- 「數位相框 2」入口移至主選單原有相框旁；進入後立即以最後選取的本機照片或 Google Drive 資料夾開始全螢幕隨機輪播。有效的保存 Drive 授權會靜默使用，過期授權改由齒輪手動重新連接，不自動重複同意流程；來源選擇只在齒輪內提供。
- 新頁面沿用原相框的時間／歌曲／歌手半透明第一列，以及音樂上一首／播放／下一首與照片上一張／下一張、齒輪、退出第二列；支援 5／10／15／30／60 秒（預設 10 秒）、第一張立即顯示及目前輪次接下來最多三張壓縮照片預載。使用獨立 v2 preference keys、index 與 ViewModel，本機 MediaStore／USB／SD／direct USB／多選行為沿用既有程式，但不遷移舊選取。
- 本機與 Drive 照片輪播在齒輪及背景時暫停，Drive 快取與預載仍沿用共用 Coil DiskCache；獨立離線相簿／索引、舊資料承接與完整 v2 仍未完成。13.7.7 的資料夾列出與播放已確認，13.7.8 介面／車機驗證待完成；版本 code 238，無資料庫 schema 變更。
- 「數位相框 2」旋轉螢幕不再重新載入：Drive 沿用已連接的工作階段與目前照片、不重列清單；本機沿用播放順序與目前照片位置，只重排版並將新尺寸套用到之後的照片。

### English

- Photo frame 2 (test) now sits beside the original frame in the main menu and opens directly into a full-screen randomized slideshow using the last selected local-photo source or Google Drive folder. A valid saved Drive authorization is reused silently; expired authorization requires an explicit reconnect from the gear without an automatic consent loop, and source selection is available only from the gear.
- The new screen keeps the original frame’s semitransparent time/song/artist first row and separate music previous/play-pause/next, photo previous/next, gear, and exit controls in the second row. It supports 5/10/15/30/60-second intervals (10 seconds by default), immediate first-image display, and prefetching up to three compressed photos ahead in the current randomized round. Independent v2 preference keys, index, and ViewModel are used; existing MediaStore, USB/SD, direct USB, and multiselect behavior is reused without migrating old selections.
- Local and Drive photo playback suspends from the gear and in the background, while Drive cache and prefetch continue using the shared Coil DiskCache. Standalone offline gallery/catalog, legacy selection migration, and the complete v2 scope remain unfinished. Version 13.7.7 folder listing and playback are confirmed; 13.7.8 UI and head-unit validation are pending. Version code 238; no database schema change.
- Photo frame 2 no longer reloads on rotation: Drive keeps its connected session and current photo without re-listing, while local playback keeps its order and position with only a layout pass and the new size applied to later photos.

## 13.7.7

### 中文

- 「數位相框 2」的 Google Drive 流程改為選取資料夾後按「使用此資料夾播放」：完整讀取所有直屬照片 metadata 分頁，再開始自動隨機全螢幕輪播。第一張先顯示，再預載最多三張壓縮照片，預載不解碼，顯示解碼長邊不超過 1920px；雲端可從齒輪暫停／繼續。歌曲上一首／播放暫停／下一首與照片上一張／下一張分開控制；本機來源保留原有自動輪播，不使用雲端預載。
- 使用共用 Coil DiskCache 與既有容量／清除設定，key 包含帳戶、檔案 ID、版本／modifiedTime／size；命中不下載，新增、缺失或變更才下載。損壞／不可用檔案略過，下一張載入時保留目前畫面；網路失敗時，工作階段內已有快取的照片仍可播放。容量為 0 時只用單一暫存檔、不預載且不保留；進背景會釋放播放資源但保留選取與快取，返回須手動重新連接。
- 本次只涵蓋 Drive 播放增量，未完成獨立離線相簿／gallery、本機資料承接或整體 v2 規畫；將原先「開始前先準備三張」調整為第一張先顯示、再向前預載最多三張以縮短首次等待。版本 code 237。實際目標車機驗證尚未完成，無資料庫 schema 變更。

### English

- Photo frame 2 now offers Use this folder to play after selecting a Google Drive folder: it consumes all direct-child photo metadata pages before starting automatic randomized full-screen playback. The first image displays first, followed by prefetching up to three compressed photos without decoding them; display decoding has a 1920px maximum long edge, and cloud pause/resume is available from the gear. Song previous/play-pause/next and photo previous/next controls are separate; local sources retain their original automatic rotation without cloud prefetch.
- The shared Coil DiskCache and existing capacity/clear settings are used, with keys containing account, file ID, and version/modifiedTime/size. Cache hits avoid downloads; new, missing, or changed versions download on demand. Corrupt or unavailable files are skipped while the current frame remains during the next load; session-cached photos can continue during network failure. Capacity 0 uses one temporary file with no prefetch or retention; background closes playback and releases resources while retaining selection and cache, and return requires an explicit reconnect.
- This increment covers Drive playback only. Standalone offline gallery, local migration, and the complete v2 plan remain future work; the original prepare-three-before-start goal is adjusted to first-image-first plus up to three ahead for faster start. Version code 237. Actual target head-unit validation is still pending, with no database schema change.

## 13.7.6

### 中文

- GMS 建置新增選用的「設定 → 相框 2（測試）」入口，進行第 0 階段 Google Drive 唯讀 OAuth 驗證；Drive 帳戶與 YouTube Music 登入分離，會讀完資料夾所有分頁後顯示完整的直屬照片 metadata 清單，只有明確預覽單張不超過 20 MiB 的 JPEG、PNG、WebP 照片時才下載，解碼長邊上限 1920px。token SDK 呼叫集中於 Drive provider；帳戶檢查、取消、停用與本機解除連接則由 Drive 專用模組處理，不接觸音樂登入。Foss／Izzy 不顯示入口。
- 圖片只使用暫存檔，載入完成後清理，不提供離線快取；三張預載、共用圖片快取、v2 本機資料承接與離線相簿仍屬後續規畫。建置開關 `-PphotoFrameV2Enabled=false` 與 `-PphotoFrameDriveEnabled=false` 可分別隱藏入口及停用 Drive；停用 Drive 時 GMS 授權依賴仍會編入。無資料庫 schema 變更，也不進行舊相框資料遷移升級。原有數位相框、本機／USB 來源、音樂登入與播放維持不變。第 0 階段實際車機 OAuth 測試尚未完成。

### English

- GMS builds add an opt-in Settings → Photo frame 2 (test) entry for phase 0 Google Drive read-only OAuth validation. Drive accounts are separate from YouTube Music login; the app consumes every folder page before showing the complete direct-photo metadata list, and downloads an individual JPEG, PNG, or WebP only for explicit preview, up to 20 MiB with a 1920px maximum long edge. Token SDK calls are confined to the Drive provider; account verification, cancellation, disabling, and local disconnect are handled by the Drive-only module without touching music login. Foss and Izzy do not expose the entry.
- Image binaries use temporary files that are cleaned after loading, with no offline cache. Three-image preloading, shared image cache, v2 local migration, and offline gallery remain planned. Build flags `-PphotoFrameV2Enabled=false` and `-PphotoFrameDriveEnabled=false` independently hide the entry and disable Drive; the GMS authorization dependency remains compiled when Drive is disabled. There is no database schema change or legacy photo-frame data migration upgrade. The original photo frame, local/USB sources, music login, and playback are unchanged. The actual phase 0 head-unit OAuth test is still pending.

## 13.7.5

### 中文

- 修正快取清理與下載完成的競態，僅清除仍符合條件的快取日期，保留最新的下載、喜愛與歌曲資料；歌曲選單訂閱藝人不再清空藝人頁面快取。
- 還原前先驗證歌手別名資料，避免格式損壞時已替換資料庫；還原沒有別名的舊備份時清除舊別名。
- 修改歌曲標題不再覆蓋最新的下載與喜愛狀態，僅修改標題時保留原歌手識別與含逗號的姓名；上傳使用目前登入的 Google 帳號索引。
- 修正播放診斷報告的錯誤時間換算與 MusicCabin 名稱。無資料庫結構變更。

### English

- Fix cache-cleanup races with completed downloads by clearing only eligible cache dates while preserving current download, like, and song data. Subscribing through the song menu no longer clears cached artist pages.
- Validate artist aliases before replacing restored database files; clear existing aliases when restoring an older backup without aliases.
- Preserve current download and like state when editing a song title, along with artist identities and names containing commas in title-only edits. Upload using the currently signed-in Google account index.
- Correct playback diagnostic timestamps and MusicCabin branding. No database schema changes.

## 13.7.4

### 中文

- 修正登入流程的字串讀取方式：錯誤訊息改在 composition 期間以 `stringResource` 解析，解決 Foss Release 建置的 6 個 lint 錯誤。

### English

- Fix how the login flow resolves strings: error messages are now resolved with `stringResource` during composition, clearing the 6 lint errors that blocked the Foss Release build.

## 13.7.3

### 中文

- 修正登入畫面頂部 header 過高：登入頁外層誤用了包含主畫面 AppBar 高度的 inset，導致 header 上方多出約 64dp 的黑色空白。現在頂部只保留系統狀態列高度，header 高度恢復正常。

### English

- Fix the oversized login screen header: the login page wrapper wrongly applied the inset containing the main app bar height, leaving about 64dp of extra black space above the header. The top now only reserves the system status bar height, restoring the normal header height.

## 13.7.2

### 中文

- 修正大量歌曲封面空白：YouTube 只對部分影片提供高解析縮圖，舊邏輯拿不到 `maxresdefault` 就直接空白。現在圖片載入失敗（404）時自動降級重試（maxres→sd→hq→mq→default），列表、播放器、通知與車機封面同步受惠。

### English

- Fix widespread blank song covers: YouTube only generates high-resolution thumbnails for some videos, and the old logic left a blank when `maxresdefault` was missing. Image loads that fail with 404 now automatically retry at lower resolutions (maxres → sd → hq → mq → default) across lists, player, notifications, and car surfaces.

## 13.7.1

### 中文

- 同步上游 13.7.0 的穩定性與效能修正：大量收藏不再一次載入全部藝人頁面快取，歷史紀錄改為先在資料庫端依顯示區段去重，快取歌單改為資料庫驅動更新且不再每秒輪詢，音訊處理器重用緩衝區。
- 保留手動編輯的歌曲標題與歌手：專輯同步不再覆寫自訂內容，歌曲編輯支援多位歌手、僅調整該歌曲的歌手關聯，並保留播放佇列中的顯示。
- 登入流程重寫：支援同一 Google 帳號下的 YouTube 頻道選擇與切換，自動重試網路恢復後的首頁資料，改善離線時帳號顯示。
- 下載與上傳強化：下載完成自動釋出播放器快取空間、上傳改為串流避免大檔記憶體不足、重複加入歌單改為批次檢查並在背景執行緒寫入。
- 播放錯誤畫面可一鍵複製完整診斷報告（含版本、裝置、串流客戶端與錯誤鏈），跨淡入淡出保留重複播放模式，通知列關閉後不再自動彈回，Listen Together 心跳干擾降低。
- 修復舊版資料庫升級（21→24 欄位補齊改為冪等），歌單追加改用實際最大位置避免位置衝突。

### English

- Sync upstream 13.7.0 stability and performance fixes: bulk screens no longer hydrate every cached artist page, History is deduplicated by display section in the database, the Cache playlist is database-driven instead of polling every second, and audio processors reuse buffers.
- Preserve manually edited song titles and artists: album sync no longer overwrites custom content, and the song editor supports multiple artists by changing only that song's artist relations while refreshing the playing queue display.
- Reworked login: pick and switch between YouTube channels on the same Google account, auto-refresh home data after network recovery, and improved offline account display.
- Stronger downloads and uploads: finished downloads free player-cache space, uploads stream instead of buffering large files in memory, and duplicate playlist checks are batched with writes off the main thread.
- Playback errors offer one-tap copyable diagnostics (version, device, stream client, cause chain), repeat mode survives crossfade swaps, dismissed media controls stay dismissed, and Listen Together heartbeat interference is reduced.
- Repair legacy database upgrades (idempotent 21→24 column backfill) and append playlist songs after the actual max position to avoid position conflicts.

## 13.6.80

### 中文

- 修正播放器「⋯」選單遺漏的藝人訂閱操作，將原下載項目換成訂閱／已訂閱，顯示主要藝人名稱並同步更新圖示與訂閱狀態。Podcast 或缺少藝人識別碼的項目不顯示此操作；歌曲下載可從迷你播放器操作。

### English

- Fix the missing artist subscription action in the player's overflow menu by replacing download with Subscribe/Subscribed, showing the primary artist's name and updating the icon and subscription state. Hide this action for podcasts or items without an artist ID; song downloads remain available from the mini player.

## 13.6.79

### 中文

- 交換迷你播放器與歌曲選單的主要操作：迷你播放器現在提供歌曲下載，歌曲選單改提供加入喜愛的歌手；同步更新下載、離線與訂閱狀態圖示及無障礙描述。
- 播放與音訊設定中的「標準化音量」預設改為關閉，「自動下載喜歡的歌曲」預設改為開啟。

### English

- Swap the primary actions between the mini player and song menus: the mini player now offers song download, while song menus offer adding the artist to favorites. Update the download, offline, subscription-state icons, and accessibility descriptions accordingly.
- Change the Playback & Audio defaults so volume normalization is off by default and automatically downloading liked songs is on by default.

## 13.6.78

### 中文

- 帳號圖示開啟的帳號設定中，隱藏「點擊以顯示 Token」與「更多內容」項目；原有 Token 編輯、顯示與登入瀏覽設定邏輯保留在程式中。
- About MusicCabin 頁面移除非必要的「社區與資訊」區塊及「這個計畫支持巴勒斯坦」頁尾文字，保留維護者、合作者與贊助入口。

### English

- Hide the “tap to show token” and “More content” entries from the account dialog while keeping their existing token editor, reveal, and login-for-browse logic in the code.
- Remove the non-essential “Community & Info” section and “This project stands with Palestine” footer from About MusicCabin, keeping maintainer, collaborator, and sponsorship entries.

## 13.6.77

### 中文

- Android 套件識別碼由 com.jajafu.metrolist.androidcar 改為 com.jajafu.musiccabin；Debug 套件為 com.jajafu.musiccabin.debug。啟動器搜尋與音樂庫捷徑同步指向新套件，檔案分享、車機封面 Provider 與辨識 action 隨新套件產生。
- 這次會另行安裝為新的 App，無法覆蓋更新 13.6.76 或更早版本。本機設定、登入、下載與資料庫不會自動移轉；請重新登入、授予權限，並重新加入需要的小工具與捷徑，確認需保留的內容後再移除舊 App。
- 保留資料庫結構、固定 Release 簽章與 MusicCabin 更新來源；之後使用新套件識別碼與相同簽章的版本可直接覆蓋更新。同步修正 README 與 Release 的升級說明。

### English

- Change the Android package ID from com.jajafu.metrolist.androidcar to com.jajafu.musiccabin, with com.jajafu.musiccabin.debug for Debug. Point launcher search and library shortcuts to the new package; file-sharing and car-artwork provider authorities and the recognition action follow the new ID.
- This installs as a separate App and cannot update version 13.6.76 or earlier in place. Local settings, login, downloads, and database are not migrated automatically. Sign in again, grant permissions, and recreate needed widgets and shortcuts; check anything you want to keep before removing the old App.
- Keep the database schema, fixed release signing key, and MusicCabin update source. Future releases with the new package ID and the same key can update in place. Align both READMEs and release upgrade guidance.

## 13.6.76

### 中文

- 關於頁將 Mo Agamy 移到合作者，保留其 GitHub、贊助連結與頭像彩蛋；在 jajafu 維護者區加入 Buy me a coffee 按鈕，連結至 https://buymeacoffee.com/clifchi。
- 統一 App、啟動器、關於頁面、通知、桌面小工具、年度回顧、錯誤報告與匯出素材的 MusicCabin 品牌，並同步 README、商店圖示與專案連結。
- 更新器與播放器設定改用 jajafu/MusicCabin 的 GitHub 來源；新的 Release 與 APK 使用 MusicCabin 名稱，更新器仍可辨識舊版 APK。
- 保留 Android 套件識別碼 com.jajafu.metrolist.androidcar、資料庫結構與固定 Release 簽章設定；既有正式版可直接覆蓋更新，無須搬移資料。新匯出使用 MusicCabinExports 與 Pictures/MusicCabin，舊檔案保持原位置。
- 保留原始 Metrolist 作者署名及上游服務協定。品牌相關文字改用新的英文資源，避免既有翻譯覆蓋新名稱；其他翻譯不變。
- 修正啟動器搜尋與音樂庫捷徑的目標套件；依專案規則將播放器設定同步 workflow 改為僅手動執行。

### English

- Move Mo Agamy into the About collaborators list, retaining his GitHub, sponsorship link, and avatar Easter egg. Add a Buy me a coffee button below maintainer jajafu, linking to https://buymeacoffee.com/clifchi.
- Unify MusicCabin branding across the app, launcher, About screen, notifications, widgets, Wrapped, crash reports, and exports; align both READMEs, store icons, and project links.
- Point the updater and player configuration sources to jajafu/MusicCabin. Use MusicCabin release titles and APK names while retaining support for older APK filenames.
- Preserve com.jajafu.metrolist.androidcar, the database schema, and fixed release signing configuration for in-place upgrades without data migration. New exports use MusicCabinExports and Pictures/MusicCabin; existing files stay where they are.
- Retain original Metrolist credits and upstream service protocols. Brand-related text uses new English resources so inherited translations cannot restore the old name; other translations are unchanged.
- Correct the target package of launcher search and library shortcuts; make the player configuration sync workflow manual-only as required by the project rules.

## 13.6.75

### 中文

- 統一 App、啟動器、關於頁面、通知、桌面小工具、年度回顧、錯誤報告與匯出素材的 MusicCabin 品牌，並同步 README、商店圖示與專案連結。
- 更新器與播放器設定改用 jajafu/MusicCabin 的 GitHub 來源；新的 Release 與 APK 使用 MusicCabin 名稱，更新器仍可辨識舊版 APK。
- 保留 Android 套件識別碼 com.jajafu.metrolist.androidcar、資料庫結構與固定 Release 簽章設定；既有正式版可直接覆蓋更新，無須搬移資料。新匯出使用 MusicCabinExports 與 Pictures/MusicCabin，舊檔案保持原位置。
- 保留原始 Metrolist 作者署名及上游服務協定。品牌相關文字改用新的英文資源，避免既有翻譯覆蓋新名稱；其他翻譯不變。
- 修正啟動器搜尋與音樂庫捷徑的目標套件；依專案規則將播放器設定同步 workflow 改為僅手動執行。

### English

- Unify MusicCabin branding across the app, launcher, About screen, notifications, widgets, Wrapped, crash reports, and exports; align both READMEs, store icons, and project links.
- Point the updater and player configuration sources to jajafu/MusicCabin. Use MusicCabin release titles and APK names while retaining support for older APK filenames.
- Preserve com.jajafu.metrolist.androidcar, the database schema, and fixed release signing configuration for in-place upgrades without data migration. New exports use MusicCabinExports and Pictures/MusicCabin; existing files stay where they are.
- Retain original Metrolist credits and upstream service protocols. Brand-related text uses new English resources so inherited translations cannot restore the old name; other translations are unchanged.
- Correct the target package of launcher search and library shortcuts; make the player configuration sync workflow manual-only as required by the project rules.

## 13.6.73

### 中文

- 當車機已掛載 USB、但廠商 MediaStore 沒有建立照片索引時，空白 USB 頁面新增按需啟動的直接瀏覽備援，可逐層開啟目錄、勾選照片，或一次選取／取消整個目錄。
- 直接瀏覽不寫死 USB 名稱，只接受系統回報為已掛載的卸除式儲存空間；平時只讀取目前目錄，選取整個目錄時才遞迴掃描，並保存原始檔案路徑而不複製照片到 App。
- 加入路徑邊界與掛載狀態檢查，USB 拔除時會將照片標記為暫時無法讀取；重新連接並重新掃描後可繼續使用。

### English

- Add an on-demand direct-browser fallback to an empty mounted USB view when the vendor MediaStore has indexed no photos. Browse directories, select individual photos, or select/deselect a whole folder.
- Discover removable storage from mounted system volumes instead of hardcoding a USB name. Read only the open directory during browsing, recurse only for whole-folder selection, and persist original file paths without copying photos into the app.
- Validate mount state and canonical path boundaries. Photos become temporarily unavailable after USB removal and can be restored by reconnecting and rescanning.

## 13.6.72

### 中文

- 裝置照片瀏覽器新增按需開啟的儲存裝置診斷，可顯示 Android SDK、系統儲存名稱、MediaStore volume、掛載狀態／路徑／UUID 與索引照片數量，協助判斷車機 USB 名稱映射及媒體索引問題。
- 診斷只在使用者開啟時查詢系統資料庫，不遍歷 USB、不解碼縮圖，也不複製照片，因此不增加 App 啟動時的掃描或記憶體成本。

### English

- Add on-demand storage diagnostics to the device photo browser, showing Android SDK, system storage description, MediaStore volume, mount state/path/UUID, and indexed photo count to identify head-unit USB naming and media-index issues.
- Diagnostics query the system database only when opened. They do not traverse USB storage, decode thumbnails, copy photos, or add startup scanning and memory cost.

## 13.6.71

### 中文

- 重新整理數位相框控制層：第一列依序顯示時鐘、歌名與歌手，第二列集中音樂、照片、選擇、設定及退出按鈕；兩列在空間不足時都會自動換行。
- 將數位相框控制層文字與圖示放大為原本的兩倍，並保留適合車機操作的觸控範圍與按鈕間距。

### English

- Reorganize the Photo frame overlay into a clock/title/artist information row and a separate row for music, photo, selection, settings, and exit controls. Both rows wrap when space is limited.
- Double the Photo frame overlay text and icon sizes while retaining touch-friendly target sizes and spacing for head units.

## 13.6.70

### 中文

- 補齊 Browse device 照片瀏覽器的繁體中文介面，包含權限、儲存空間、資料夾選取、載入狀態與錯誤提示。
- 將輪播間隔改為 5／10／15／30／60 秒離散橫式拉桿；拖動時即時顯示秒數，放開後才儲存，且儲存時不再閃爍整個設定面板。

### English

- Complete the Traditional Chinese interface for the Browse device photo browser, including permissions, storage, folder selection, loading states, and errors.
- Replace the slideshow interval tap cycle with a discrete horizontal slider for 5/10/15/30/60 seconds. It previews the value while dragging, saves on release, and no longer flashes the settings panel while persisting.

## 13.6.69

### 中文

- 移除在部分車機上無法正常工作的系統檔案選擇器、SAF 資料夾選擇器及重新授權入口；數位相框統一透過 Browse device 選取 MediaStore 已索引的照片或整個目錄。
- 保留舊版本已保存照片與資料夾來源的讀取、重新掃描及移除相容性，不會複製原始照片。

### English

- Remove the system file picker, SAF folder picker, and reauthorization actions that fail on some head units. Photo frame now uses Browse device exclusively to select MediaStore-indexed photos or entire folders.
- Preserve reading, rescanning, and removal compatibility for photo and folder sources saved by earlier versions without copying original photos.

## 13.6.68

### 中文

- Browse device 新增 MediaStore 目錄篩選，可一次選取或取消目前目錄內的所有照片；目錄只讀取系統索引與照片 URI，不複製圖片或建立額外縮圖快取。

### English

- Add MediaStore folder filtering to Browse device, with one-tap selection or deselection of every photo in the current folder. Folder discovery reads only the system index and photo URIs without copying images or creating extra thumbnail caches.

## 13.6.67

### 中文

- 數位相框新增按需載入的 MediaStore 照片瀏覽器，可分開檢視系統已建立索引的內部儲存與 USB／SD 儲存卷，分頁載入縮圖並一次勾選多張照片；原始照片不會複製到 App。
- 照片權限只在開啟裝置瀏覽器時申請，未使用相框時不掃描儲存空間；縮圖不寫入共用快取，並保留原有系統檔案選擇器與資料夾選擇器作為相容備援。

### English

- Add an on-demand MediaStore browser to Photo frame. Browse indexed internal and USB/SD volumes separately, load thumbnails in pages, and select multiple photos without copying originals into the app.
- Request photo access only when the device browser is opened and never scan storage at app startup. Browser thumbnails bypass shared caches, while the existing system file and folder pickers remain available as compatibility fallbacks.

## 13.6.66

### 中文

- 修正車機選取照片後立即顯示需要重新授權的問題；在選擇器回傳暫時 URI 權限的 callback 期間立即保存存取權，再進行非同步掃描。

### English

- Fix head units immediately reporting that photo access must be renewed. Picker URI grants are now persisted during the activity-result callback before asynchronous scanning begins.

## 13.6.65

### 中文

- 修正數位相框直式螢幕的控制列排版；設定與選擇照片按鈕不再被推到畫面外，窄螢幕會自動換行顯示。

### English

- Fix Photo frame controls on portrait screens. Settings and photo-selection buttons are no longer pushed off-screen; controls wrap automatically on narrow displays.

## 13.6.64

### 中文

- 針對車機相容性，照片選擇優先使用標準文件選擇器，失敗時改用系統內容選擇器；無相容選擇器時顯示明確提示，不再誤報為照片讀取錯誤。

### English

- Improve head-unit compatibility by preferring the standard document picker for photos and falling back to the system content picker. Show a clear message when no compatible picker exists instead of reporting a misleading photo-read error.

## 13.6.63

### 中文

- 數位相框新增播放／暫停、上一張與下一張照片控制；手動換片後會繼續自動輪播，音樂上一首／下一首控制維持原功能。

### English

- Add Play/Pause and previous/next photo controls to Photo frame. Manual navigation continues the automatic slideshow, while the existing music previous/next controls remain unchanged.

## 13.6.62

### 中文

- 補齊數位相框的繁體中文介面，會跟隨系統語言顯示中文標題、按鈕、設定、錯誤提示與無障礙描述。

### English

- Complete the Traditional Chinese localization for Photo frame, including titles, buttons, settings, errors, and accessibility descriptions selected by the system language.

## 13.6.61

### 中文

- 延後 Listen Together 管理器與網路用戶端的建立，僅在開啟一起聽功能、整合設定或使用邀請連結時初始化，降低一般啟動時的記憶體與背景工作成本。
- 保留播放服務的房間狀態同步與既有一起聽功能；初始化流程改為一次性，避免重複建立偏好與事件觀察工作。

### English

- Defer creation of the Listen Together manager and network client until the feature, its integration settings, or an invitation link is opened, reducing startup memory and background work for normal playback.
- Preserve room-state handling in the playback service and existing Listen Together behavior while making initialization one-shot so preference and event observers cannot be duplicated.

## 13.6.60

### 中文

- 主選單以數位相框取代一起聽，直接開啟全螢幕照片頁；沒有照片時保持空白背景，音樂播放不中斷。
- 相框提供透明控制層，顯示時鐘與歌曲資訊，並可使用上一首、下一首、選擇照片、設定與退出。
- 支援多次加入單張照片、內部儲存或 USB 資料夾遞迴掃描、來源移除及清空選取；原始照片不會被複製或刪除。
- 提供隨機不重複輪播、交叉淡入淡出、5／10／15／30／60 秒間隔、填滿或完整顯示，以及時鐘與歌曲資訊開關。
- 相框採延遲初始化、限制圖片解碼尺寸並避免將照片留在共用快取；離開相框或進背景會停止載入與換片。失效來源可重新授權，USB 重接後可重新掃描。
- 一起聽仍保留於設定 → 整合及選用的頂部工具列捷徑；資料庫結構與既有音樂播放核心不變。請於停車時使用相框，本功能不提供 Android Auto 照片顯示。

### English

- Replace Listen Together in the main menu with Photo frame, opening a full-screen photo page with a blank background before selection while music keeps playing.
- Add transparent controls for the clock, song information, Previous/Next, photo selection, settings, and exit.
- Support repeated photo selections, recursive device/USB folder scans, source removal, and clearing selections without copying or deleting original photos.
- Add shuffled non-repeating playback, crossfades, 5/10/15/30/60-second intervals, fit/crop modes, and clock/song-information toggles.
- Initialize the frame on demand, bound image decoding size, and bypass the shared photo cache; leaving the frame or backgrounding the app stops image loading and slideshow timers. Reselect inaccessible sources or rescan after reconnecting a USB drive.
- Keep Listen Together under Settings → Integrations and its optional top-bar shortcut, without changing the database schema or existing music playback core. Use the frame while parked; photos are not displayed in Android Auto.

## 13.6.59

### 中文

- 移除歌詞羅馬化功能、相關設定與內建轉寫字典，縮減 APK 體積；一般原文歌詞與同步歌詞顯示維持不變。
- 清理羅馬化移除後的未使用資源與物件狀態，並修正 Discord 連線說明文字遺失問題。

### English

- Remove lyric romanization, its settings, and bundled transliteration dictionaries to reduce APK size; original and synced lyric display remain available.
- Clean up unused resources and object state left by the removal, and restore the missing Discord connection information text.

## 13.6.56

### 中文

- 在暫停狀態使用上一首或下一首後會自動開始播放，並統一套用於播放器按鈕、封面與迷你播放器滑動、桌面小工具、播放通知、鎖定畫面及車機媒體控制。

### English

- Automatically start playback after using Previous or Next while paused, consistently covering player buttons, artwork and mini-player swipes, home-screen widgets, playback notifications, the lock screen, and car media controls.

## 13.6.55

### 中文

- 更新通知、一起聆聽操作、音樂鬧鐘與歌曲辨識結果使用明確目的元件建立不可變 PendingIntent，防止通知或排程動作被其他應用程式攔截或重新導向，同時保留原有 action、資料、request code 與操作行為。

### English

- Use explicit destination components for immutable PendingIntents in update notifications, Listen Together actions, music alarms, and recognition results, preventing interception or redirection while preserving their existing actions, data, request codes, and behavior.

## 13.6.53

### 中文

- 首頁不再顯示 YouTube 推薦中的「再聽一次」與「翻唱與重混」區塊，並由後續的其他推薦補足最多 3 個區塊。

### English

- Hide YouTube's “Listen again” and “Covers & remixes” rows from Home, allowing later recommendations to fill the three-row limit.

## 13.6.52

### 中文

- 修正目前 YouTube 播放器版本 `ca042962` 尚未同步至本專案鏡像，導致所有歌曲顯示 `IO_UNSPECIFIED (2000)` 的問題；內建設定已與最新權威資料對齊。
- 播放器設定仍優先由本專案自行託管；偵測到目前播放器版本缺失時，會直接查詢 zemer-cipher 權威來源並保存有效結果，避免每日鏡像同步空窗再次中斷播放。
- 移除無法解決設定缺失、只會讓每首歌曲重試三次後跳到下一首的回復流程，恢復與上游一致的錯誤處理。
- Release 套件識別碼改為 `com.jajafu.metrolist.androidcar`，可與原始 Metrolist 同時安裝。這次轉換會被 Android 視為新 App，舊版的本機資料與登入不會自動移轉；後續版本仍可用固定簽章直接覆蓋更新。

### English

- Fix every song failing with `IO_UNSPECIFIED (2000)` because the current YouTube player `ca042962` had not reached this repository's mirror; the bundled table now matches the latest authoritative data.
- Continue preferring this project's self-hosted player configurations, but fetch and cache the authoritative zemer-cipher table when the current player remains missing so a mirror-sync window cannot interrupt playback again.
- Remove the ineffective recovery path that retried each song three times and advanced to the next track without repairing a missing configuration, restoring upstream-aligned error handling.
- Change the Release package ID to `com.jajafu.metrolist.androidcar` so it can coexist with the original Metrolist app. Android treats this one-time transition as a new App, so old local data and login state are not migrated automatically; later versions still update in place with the fixed signing key.

## 13.6.51

### 中文

- 修正 YouTube 在串流來源尚未辨識完成前回傳「Sign in to confirm you're not a bot」時，播放器會立即停止且顯示 `IO_UNSPECIFIED (2000)` 的問題。
- 未解析完成的串流錯誤現在會清除舊來源資訊並有限次數重新取得播放網址；既有的重試上限仍會防止持續失敗或無限迴圈。

### English

- Fix playback stopping immediately with `IO_UNSPECIFIED (2000)` when YouTube returns “Sign in to confirm you're not a bot” before a stream client has been identified.
- Unresolved stream failures now discard stale client information and retry URL resolution a bounded number of times, while the existing retry limit still prevents repeated failures or retry loops.

## 13.6.50

### 中文

- 藝術家延伸內容與 YouTube 瀏覽頁改用型別安全導航，移除容易混淆多個查詢參數的手動路由字串。
- 導航系統會安全保存含有斜線、問號、井號與 `&` 的 YouTube 參數，避免頁面開啟時參數遭截斷或遺失。

### English

- Use type-safe destinations for artist overflow content and YouTube browse pages, removing manually assembled routes that could confuse multiple query parameters.
- Preserve YouTube parameters containing slashes, question marks, hashes, and ampersands so navigation no longer truncates or loses them while opening a page.

## 13.6.49

### 中文

- 等化器、播放速度標題與 Parametric EQ 匯出使用明確地區格式，避免不同語系產生不一致或無法匯入的數字。
- 線上播放清單與 Podcast 標題改為只在捲動狀態跨越顯示門檻時重組；小工具預覽中的裝飾圖像明確排除無障礙朗讀。
- 移除 9 個可確認沒有程式或動態名稱引用的舊圖示、字型別名與啟動畫面資源。

### English

- Use explicit locale formatting for equalizer labels, playback-speed titles, and Parametric EQ exports so numbers remain appropriate for display and portable for file import.
- Recompose online playlist and podcast titles only when scrolling crosses the visibility threshold, and explicitly exclude decorative widget-preview images from accessibility announcements.
- Remove nine obsolete icons, a font alias, and launcher resources with no code or dynamic-name references.

## 13.6.48

### 中文

- 排行榜與探索頁改用明確的內容、載入與錯誤狀態；請求失敗時會停止載入動畫並顯示重試操作，成功載入的另一部分內容仍可保留顯示。
- 首頁載入與下拉重新整理加入單次執行及 `finally` 狀態復原，資料庫或網路處理發生例外時不再永久顯示旋轉指示。

### English

- Give Charts and Explore explicit content, loading, and error states so failed requests stop the loading animation, offer retry, and preserve any other content that loaded successfully.
- Make Home loading and pull-to-refresh single-flight operations restore their indicators in `finally`, preventing database or network exceptions from leaving a permanent spinner.

## 13.6.47

### 中文

- Android Auto 搜尋與語音播放改用 YouTube 搜尋摘要中的相關性歌曲排序，相同回應會穩定選擇相同的最佳歌曲。
- 線上結果會直接建立播放器項目，背景寫入 Room 不再立即查回，避免冷資料庫競態丟失歌曲；語音播放會建立可續頁的相關歌曲 Radio queue，沿用既有自動延伸與重試機制。

### English

- Use relevance-ranked songs from YouTube search summaries for Android Auto search and voice playback, making selection deterministic for the same response.
- Build playable items directly from online results instead of racing an asynchronous Room insert/read, and seed an extendable related-song radio queue that uses the existing continuation and retry system.

## 13.6.46

### 中文

- 連續使用「播放下一首」時改為依請求先後順序插入，不再讓較新的歌曲插到較舊請求前面。
- 開啟隨機播放時會將目前歌曲後的完整手動優先區塊排在自動歌曲前；切歌、重複播放、刪除、移動、換新或清空佇列後會同步縮減或重置追蹤狀態。

### English

- Keep repeated Play Next requests in first-in-first-out insertion order instead of placing newer requests before earlier ones.
- Keep the complete manual-priority block ahead of automatic songs during shuffle, reconciling or resetting its state after transitions, repeats, removals, moves, queue replacement, and clearing.

## 13.6.45

### 中文

- Coil 解碼或載入的封面會先複製成獨立、不可變的 ARGB_8888 軟體 Bitmap，再交給 Media3 使用。
- 來源圖片已回收或複製失敗時改用安全的小型替代圖，避免 Android 15 在通知、鎖定畫面或車機媒體控制縮放封面時崩潰。

### English

- Copy artwork decoded or loaded by Coil into an independently owned, immutable ARGB_8888 software bitmap before handing it to Media3.
- Return a small safe fallback when the source is recycled or copying fails, preventing Android 15 crashes while notifications, lock-screen metadata, or car controls scale artwork.

## 13.6.44

### 中文

- 遠端喜歡歌曲清單核對時，會保留尚未成功送出的最新本機按讚或取消按讚，避免離線操作被遠端舊狀態覆蓋。
- 沒有待處理本機操作時仍接受遠端取消按讚；裝置本機歌曲不會送往 YouTube，待處理按讚尚未清空時也不會把完整同步誤記為成功。

### English

- Preserve the latest pending local like or unlike while reconciling the remote liked-songs playlist so stale remote state cannot overwrite offline actions.
- Continue accepting remote unlikes when no local action is pending, never send device-local songs to YouTube, and do not mark a full sync successful while song-like updates remain pending.

## 13.6.43

### 中文

- 切換歌曲時會取消仍在等待的即時靜音跳轉、清除服務狀態並重置目前播放器的靜音偵測器。
- 延遲跳轉及每次連續跳轉前都會核對播放器、歌曲 ID 與佇列索引，避免上一首的靜音工作跳轉下一首。

### English

- Cancel pending instant-silence seek work, clear service state, and reset the active player's silence detector whenever the track changes.
- Verify the player, media ID, and queue index after the debounce and before every follow-up seek so stale work from the previous track cannot move the next one.

## 13.6.42

### 中文

- 遠端播放列表同步會先依 browse ID 去重，並在同一輪同步中記住新建立的本機項目，避免產生重複播放列表。
- 清理本機重複播放列表時改用輕量的播放列表資料；待處理編輯、正在修改與寬限期內項目不會被刪除，其他重複項目的已下載歌曲會先合併至保留項目。

### English

- Deduplicate remote playlists by browse ID and track newly inserted local records during the same sync pass to prevent duplicate playlist creation.
- Use lightweight playlist entities for local duplicate cleanup; preserve pending, actively modified, and grace-period records, and merge downloaded songs before removing other duplicates.

## 13.6.41

### 中文

- 歌曲批次讀取與播放列表重複歌曲檢查改為每 900 個 ID 分批查詢，避免大型播放列表超過 SQLite 綁定參數上限而崩潰。
- 空清單不再送入 Room 查詢；重複 ID 只回傳一次，跨批次結果會依輸入 ID 第一次出現的順序排列。

### English

- Split bulk song reads and playlist duplicate checks into queries of 900 IDs to prevent large playlists from exceeding SQLite bind-variable limits.
- Empty lists bypass Room queries, duplicate IDs produce one result, and combined results follow each input ID's first occurrence.

## 13.6.40

### 中文

- Podcast、UGC 與未知媒體型態不再略過 WEB_REMIX 串流驗證，驗證失敗時會繼續嘗試其他播放來源。
- WEB_REMIX 實際播放發生 `IO_UNSPECIFIED` 時，會在有限重試內排除該來源並重新解析；其他來源的相同錯誤不再無意義地重試同一網址。

### English

- Validate WEB_REMIX streams for podcast, UGC, and unknown media types, continuing through other playback sources when validation fails.
- When WEB_REMIX playback returns `IO_UNSPECIFIED`, exclude that source and resolve again within the existing retry limit; the same error from other clients no longer retries the same unsuitable URL.

## 13.6.39

### 中文

- 修正首頁快速存取歌曲在同步或刪除期間從資料庫消失時，畫面仍以非空值存取歌曲而造成的崩潰。
- 播放與歌曲選單會使用最新資料；資料列剛移除時則暫時使用畫面原有項目，直到首頁清單完成更新。

### English

- Fix a Home quick-access crash when a song disappears from the database during synchronization or deletion while the composed item still accesses it as non-null.
- Playback and song menus use the latest data, with the original displayed item as a temporary fallback until the Home list refreshes.

## 13.6.38

### 中文

- 音樂庫下拉重新整理現在會加入已排隊或執行中的完整同步，避免自動同步後立刻重複執行第二次完整同步。
- 重複下拉會共用同一個同步工作，旋轉指示會持續到實際工作完成；部分同步失敗時會顯示重試提示。

### English

- Make library pull-to-refresh join a queued or running full sync, preventing a second complete sync from running immediately after auto-sync.
- Repeated pulls now share one sync operation, keep the refresh indicator active until the actual work finishes, and show a retry message after partial failure.

## 13.6.37

### 中文

- 將車機首頁精簡為分類按鈕、12 個本機快速存取項目、帳號播放列表及最多 3 個 YouTube 官方推薦區塊。
- 停止載入重複且耗費資源的每日探索、社區歌單、自訂相似推薦、情境與類型、隨機首頁排序及無限分頁，並移除對應的內容設定選項。

### English

- Streamline the car home screen to category chips, 12 local quick-access items, account playlists, and at most three official YouTube recommendation sections.
- Stop loading duplicate and resource-intensive daily discovery, community playlist, custom similar recommendation, mood-and-genre, randomized home ordering, and infinite pagination sections, and remove the related content settings.

## 13.6.36

### 中文

- 將 App、播放器服務、一起聆聽、歌詞與 ViewModel 的 DataStore 設定讀取改為非同步讀取或記憶體快取，避免同步磁碟存取阻塞主執行緒。
- 播放佇列、電台、自動混音與 Podcast 播放位置的協程失敗現在會記錄具體操作來源與完整錯誤，不再靜默吞掉例外。

### English

- Move DataStore preference reads in the app, playback service, Listen Together, lyrics, and ViewModels to asynchronous reads or in-memory snapshots to prevent synchronous disk access from blocking the main thread.
- Record the specific operation and full error when queue, radio, automix, or podcast-position coroutines fail instead of silently swallowing exceptions.

## 13.6.35

### 中文

- Return YouTube Dislike 服務無法使用或回傳異常時，仍會保留 YouTube 已成功取得的歌曲媒體資訊，只有觀看、按讚與倒讚數暫時留空。

### English

- Preserve successfully retrieved YouTube media details when Return YouTube Dislike is unavailable or returns an invalid response; only view, like, and dislike counts remain unavailable.

## 13.6.34

### 中文

- 將 App 執行時的播放器設定與日期更新來源改為本專案的 GitHub 儲存庫，降低原始 Metrolist 遠端檔案遺失所造成的風險。

### English

- Point runtime player configuration and date updates to this project's GitHub repository, reducing reliance on the original Metrolist remote files.

## 13.6.33

### 中文

- 關閉串流網址驗證使用的 HTTP response，避免資源未釋放與連線累積。

### English

- Close HTTP responses used for stream URL validation to prevent leaked resources and accumulating connections.

## 13.6.32

### 中文

- 將備份檔案預覽與串流驗證移至背景執行緒，避免大型檔案操作阻塞介面。

### English

- Move backup file preview and streaming validation work off the main thread so large files do not block the UI.

## 13.6.31

### 中文

- 將喜歡歌曲的同步更新排入持久化、依序處理的佇列，避免快速操作時遺失或覆蓋更新。

### English

- Serialize durable liked-song synchronization updates so rapid actions do not lose or overwrite changes.

## 13.6.30

### 中文

- 服務重新啟動後恢復可延伸的 YouTube 播放佇列，讓自動載入更多歌曲可以繼續運作。

### English

- Restore extendable YouTube playback queues after service restarts so automatic loading can continue.

## 13.6.29

### 中文

- 修正隨機播放接近佇列尾端時的判斷，改為依照實際隨機播放順序載入後續歌曲。

### English

- Fix queue-end detection during shuffle playback by following the actual shuffled order when loading more songs.

## 13.6.28

### 中文

- 修正電台分頁結束後無法繼續產生推薦歌曲的問題。

### English

- Fix radio playback stopping when the current continuation page is exhausted.

## 13.6.27

### 中文

- 新增適合車機操作的播放清單格狀選擇器，放大項目與操作區域。
- CI 增加 lint 錯誤回歸檢查。
- 限制外部控制入口，避免未授權的控制路徑被使用。
- 修正下載網址快取的執行緒安全問題。
- 自動載入更多歌曲失敗時加入重試機制。
- 修正小型歌曲資料庫的播放處理、Android 版本相容性例外、備份替換復原，以及過期播放佇列請求。
- 修正音訊 ducking 後音量未恢復的問題。
- 修正同步完成狀態，使背景同步結果能被正確記錄。

### English

- Add a car-friendly grid playlist picker with larger items and touch targets.
- Add a lint-error regression gate to CI.
- Restrict external control entry points to prevent unauthorized control paths.
- Fix thread safety in the download URL cache.
- Retry failed automatic load-more requests.
- Fix playback for small song libraries, Android-version-specific service exceptions, recoverable backup replacement, and stale queue requests.
- Restore volume correctly after audio-focus ducking.
- Record background synchronization completion accurately.

## 13.6.26

### 中文

- CI 增加 lint 錯誤回歸檢查，防止新的編譯或靜態分析錯誤被忽略。

### English

- Add a lint-error regression gate to CI so new build or static-analysis errors are not missed.

## 13.6.25

### 中文

- 限制外部控制入口，改善應用程式的安全性。

### English

- Restrict external control entry points to improve application security.

## 13.6.24

### 中文

- 修正下載網址快取的執行緒安全問題，降低並行下載時的錯誤風險。

### English

- Fix thread safety in the download URL cache to reduce failures during concurrent downloads.

## 13.6.23

### 中文

- 自動載入更多歌曲失敗時加入重試機制，改善播放清單接近尾端時的連續播放。

### English

- Retry failed automatic load-more requests to improve continuous playback near the end of a playlist.

## 13.6.22

### 中文

- 修正小型歌曲資料庫的播放處理，避免歌曲數量較少時的錯誤。

### English

- Fix playback handling for small song libraries and avoid errors when only a few songs are available.

## 13.6.21

### 中文

- 增加 Android 特定版本服務例外的防護，改善背景播放穩定性。

### English

- Guard against Android-version-specific service exceptions to improve background playback stability.

## 13.6.20

### 中文

- 讓備份還原的檔案替換流程可復原，降低替換中斷造成資料無法使用的風險。

### English

- Make backup replacement during restore recoverable, reducing the risk of unusable data after an interrupted replacement.

## 13.6.19

### 中文

- 防止過期的播放佇列請求覆蓋較新的播放狀態。

### English

- Prevent stale queue requests from overwriting newer playback state.

## 13.6.18

### 中文

- 修正導航或其他音訊焦點事件暫時降低音量後，播放音量沒有恢復的問題。

### English

- Fix playback volume not being restored after navigation or other audio-focus ducking events.

## 13.6.17

### 中文

- 修正同步完成狀態的記錄，讓背景同步結果能被正確判定。

### English

- Fix synchronization completion tracking so background sync results are reported accurately.

## 13.6.16

### 中文

- 持久化播放清單歌曲移除操作，確保登出、重新登入或同步延遲後仍能套用刪除結果。

### English

- Persist playlist song removals so deletions are retained across logout, login, or delayed synchronization.

## 13.6.15

### 中文

- 持久化尚未送出的播放清單編輯，避免網路或背景同步中斷時遺失變更。

### English

- Persist pending playlist edits so changes are not lost when network or background synchronization is interrupted.

## 13.6.14

### 中文

- 改善 YouTube 播放清單同步可靠性，修正手機端與 YouTube 端更新延遲或不一致的情況。
- 更新專案文件與代理規範，要求 Release notes 依實際變更完整填寫。
- 移除已停用的 Download 收藏歌曲 JSON 備份說明與相關流程。
- 穩定自動電台佇列的延續播放。

### English

- Improve YouTube playlist synchronization reliability and fix delayed or inconsistent updates between the app and YouTube.
- Update project documentation and agent rules to require complete release notes based on actual changes.
- Remove the obsolete Download-folder liked-song JSON backup documentation and workflow.
- Stabilize automatic radio queue continuation.

## 13.6.13

### 中文

- 穩定自動電台佇列延續播放，改善播放清單播到尾端後沒有新歌曲的情況。

### English

- Stabilize automatic radio queue continuation when playback reaches the end of the current list.

## 13.6.12

### 中文

- 修正應用程式標籤與關於頁顯示不一致，確保品牌名稱顯示為 `Metrolist_AndroidCar`。

### English

- Fix inconsistent application labels and About-screen branding so the project name is shown as `Metrolist_AndroidCar`.

## 13.6.11

### 中文

- 將新的黑色專案標誌套用到應用程式、通知與待機播放控制等顯示位置。
- 修正收藏歌曲檔案重複建立的問題。

### English

- Apply the new black project logo across the app, notifications, and playback controls shown while idle.
- Prevent duplicate liked-song files from being created.

## 13.6.10

### 中文

- 修正收藏歌曲 JSON 檔案因同名檔案而不斷產生副本的問題。

### English

- Fix liked-song JSON exports repeatedly creating duplicate files when a file with the same name already exists.

## 13.6.9

### 中文

- 更新應用程式圖示與通知圖示，改用 AndroidCar 專案品牌圖案。

### English

- Update the application and notification icons with the AndroidCar project branding.

## 13.6.8

### 中文

- 在關於頁新增專案維護者 `jajafu` 與 GitHub 連結。
- 調整羅馬化、外觀，以及播放與音訊設定的預設值，使車機使用更簡潔。

### English

- Add project maintainer `jajafu` and a GitHub link to the About screen.
- Adjust default Romanization, appearance, and playback/audio settings for a simpler car-focused experience.

## 13.6.7

### 中文

- 調整預設設定：關閉羅馬化內容、頂部欄「一起聆聽」與不必要的自動播放清單選項；網格大小預設為大，並保留喜歡歌曲與已下載歌曲的自動播放清單。

### English

- Adjust defaults: disable Romanization content, top-bar Listen Together, and unnecessary automatic playlists; use a large grid by default while keeping liked and downloaded songs enabled.

## 13.6.6

### 中文

- 修正 YouTube 縮圖尺寸處理，恢復正常的圖片載入與顯示。

### English

- Fix YouTube thumbnail resizing and restore correct image loading and display.

## 13.6.5

### 中文

- 更新程式內更新檢查的版本比較方式，正確處理多位數版本號，避免錯誤判斷更新狀態。

### English

- Use semantic version comparison for update checks so multi-digit version numbers do not produce incorrect update states.

## 13.6.4

### 中文

- 新增使用固定 Android 簽章金鑰的 Foss Release 更新流程。
- 支援從 GitHub Release 取得並套用簽章一致的更新，改善重新安裝時的資料保留。

### English

- Add a signed Foss Release update flow using a persistent Android signing key.
- Support updates from GitHub Releases with consistent signing so reinstalling can preserve app data.

## 13.6.3

### 中文

- 將 Material 3 的棄用 `rememberModalBottomSheetState` 遷移至新版 bottom sheet API，保留隱藏與半展開行為。
- GitHub Actions 改為僅建置 Foss 版本，並維持手動執行流程。

### English

- Migrate the deprecated Material 3 `rememberModalBottomSheetState` calls to the new bottom-sheet API while preserving hidden and half-expanded behavior.
- Configure GitHub Actions to build only the Foss variant and remain manually triggered.

## 13.6.2

### 中文

- 更新 Room 破壞性遷移 fallback，明確使用 `dropAllTables` 參數以符合 Room 2.7 新版 API。

### English

- Update the Room destructive-migration fallback to use the explicit `dropAllTables` parameter required by the Room 2.7 API.

## 13.6.1

### 中文

- 修正 MusicService 與安全相關的 Kotlin 編譯警告，降低背景播放與外部控制的風險。

### English

- Resolve Kotlin compiler warnings in MusicService and security-related code, reducing risks around background playback and external control.

## 13.6.0

### 中文

- 建立 Metrolist AndroidCar 客製版本，加入車機導向的播放與橫向設定介面。
- 建立中英文雙語專案文件與客製化品牌資訊。
- 將 GitHub Actions 簡化為手動執行的 Foss APK 建置與 Release 流程。

### English

- Establish the customized Metrolist AndroidCar build with car-focused playback and landscape settings UI.
- Add bilingual project documentation and customized branding information.
- Simplify GitHub Actions to a manually triggered Foss APK build and release flow.
