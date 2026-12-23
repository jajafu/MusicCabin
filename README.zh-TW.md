[English](README.md) | [繁體中文](README.zh-TW.md)

# MusicCabin

MusicCabin 是 [Metrolist](https://github.com/MetrolistGroup/Metrolist) 的 Android 車機與TV導向客製分支。Metrolist 是一個開源的 Android YouTube Music 用戶端。


## 主要特色

以下是在 Metrolist 之上新增的客製功能。完整版本歷史請見 [`changelog.md`](changelog.md)；本頁只描述目前功能。

- **相框KTV**：
   - 全螢幕本機／USB 照片輪播，含時鐘、歌曲資訊、音樂與照片控制及相框內設定。
   - 播放間隔拉桿（5／10／15／30／60 秒）
   - 完整顯示／裁切填滿
   - 沒有照片可顯示時（未導入、全部讀取失敗或雲端尚無照片），直接顯示目前播放歌曲的封面
   - 方向不合的照片會在同一間隔併排顯示
   - 歌詞顯示開關、歌詞簡轉繁開關
   - 人聲減弱（原唱／伴唱切換）：可直接在相框控制列一鍵切換原唱／伴唱或於設定面板開啟，壓低立體聲中央人聲方便跟唱，離開相框畫面或滑掉背景工作時自動關閉（相框KTV、相框KTV2、TV 相框皆支援且狀態互通；僅適用本機立體聲播放）
   - 歌詞於畫面下方，同時顯示前一句、目前句與後一句，依播放方向滑動，逐字掃光
   - 照片輪播／MV 播放切換：相框 KTV、相框 KTV 2 與 TV 相框控制列「人聲減弱」旁提供模式切換按鈕（預設照片輪播），切換至 MV 播放時可全螢幕播映 MV 並切換 `480p`／`720p`／`1080p` 解析度（純音訊曲目自動顯示專輯封面）
   - 相框 KTV、相框 KTV 2 與 TV 相框底部皆提供播放進度條：控制列顯示時可拖動或以遙控器調整進度並即時預覽對應歌詞，控制列隱藏時自動縮為最底邊極細純顯示進度線
   - 控制列可一鍵更換歌詞來源
   - 控制列均有歌詞偏移 −／＋按鈕，每次 50ms
   - 手機版歌詞逐字時間軸編輯器：可調整每個字的時間、由行級歌詞產生時間軸骨架，並將結果儲存為手動歌詞
     儲存時會以增強型 LRC 重建編輯內容，未支援的中介標記行可能會被移除
   - 可選：開啟 App 時自動進入相框（手機在設定 → 播放與音訊 → 其他；TV 在相框的「顯示」設定）。FOSS 版為相框KTV、GMS 版為相框KTV2
   - 車機顯示 QR code，手機掃描後開啟網址(可走手機熱點同區域網路下)，手機選擇照片後先壓縮再直接傳入相框，不需USB裝置，同一手機網頁還有「點歌」分頁：搜尋歌曲、插播、加到待播清單最後、調整待播順序或移除待播歌曲，並每 10 秒自動更新目前播放與待播清單
   - GMS可自行編譯設定google Oauth，直接存取個人雲端硬碟照片，請參閱 [Google Drive 測試指南](docs/photo-frame-google-drive-testing.zh-TW.md)。

- **TV 遙控器體驗**（Google TV／Android TV）：
  - 獨立 TV 操作介面
  - 歌曲列（含播放佇列）可用遙控器按愛心、長按歌曲加入喜愛與加入歌單，底部播放列亦提供愛心快捷鍵
  - 側欄「收藏」集中喜愛歌曲與收藏歌單
  - 歌單詳情可全部播放、收藏及編輯本地歌單
  - 關閉螢幕持續播放，「停止並退出」會結束播放與服務，一般返回則保留背景播放
  - TV 相框可用遙控器操作輪播、設定與換歌詞，控制列「人聲減弱」旁亦提供**照片輪播（預設）／MV 播放**切換按鈕，切入 MV 播放模式時可直接切換 `480p`／`720p`／`1080p` 解析度
  - TV 首頁頂部與手機「設定 → 內容」提供共用「**僅顯示有影片音樂**」開關（預設關閉），開啟後線上首頁、搜尋、TV 收藏／歌單、相框手機點歌與點播產生的播放／電台佇列皆僅顯示、搜尋並續播官方 MV（點選單曲時仍保留使用者點選的該首歌曲）
  - 側欄「帳號」頁在未登入時顯示 QR code、電視網址與 6 位數配對碼；同一 Wi-Fi 下用手機帳號選單授權，即可登入
  - 登入後可同步推送 YouTube 播放清單到電視並同步收藏。

- **車載介面**：
  - 播放島與相框文字以手機大小為 1 倍基準，依螢幕短邊放大至自動縮放上限（預設 2 倍、最多 3 倍；設定 → 外觀，或 TV 相框顯示設定）。
  - 首頁為分類按鈕、12 個快速存取、帳號歌單
  - 獨立音樂音量，可降低音量避免音樂超過導航音量。進入歌曲頁面後，右下方三個小點，點擊後可看到音量調整與EQ設定

- **MusicCabin 適合以下使用情境**：

  - 車內乘客需要跟隨歌曲歡唱時，切換相框KTV或歌曲歌詞頁面
  - 家庭使用電視進行歡唱，背景可以是家庭旅遊照片、風景照片、或其他個人喜好照片，一邊唱歌一邊欣賞過往精彩照片回顧。
  - 親朋好友共同在家歡樂，提供KTV基礎功能，毋需另購KTV專業設備，並可讓所有親友上傳照片同樂。

- **喜愛歌曲自訂排序**：在「喜愛的歌曲」的排序選單切到「自訂」後，可按住拖曳把手自行排列順序；順序只存在本機、不會同步到 YouTube Music，Android Auto 瀏覽喜愛歌曲時也會跟隨。

- **車機離線瀏覽已存歌單**：Android Auto 沒有網路時（隧道、地下停車場等）仍可瀏覽「YouTube 建議歌單」清單（顯示最後一次成功載入的結果）；收藏後尚未同步完成的歌單，瀏覽或播放時會自動連線載入一次，離線則顯示提示文字。

- **車機釘選歌單與佇列控制**：App 內釘選（速度撥號）的歌單會出現在 Android Auto 根目錄的「釘選歌單」區塊（上限 10 筆，可在設定中開關排序）；本機與已收藏歌單離線可瀏覽，未收藏的遠端歌單以線上載入。車機上歌曲長按選單的「下一首播放」「加入佇列」可用（插入位置由 Android Auto 決定）。
- **內容過濾**：可選擇隱藏 Podcast、封鎖疑似 AI 生成歌手，並從 YouTube 歌手選單或「內容」設定頁加入指定歌手（輸入頻道 ID）到隱藏清單；設定會套用到首頁與搜尋結果。

- **音樂錄影帶播放與全螢幕 MV KTV**：設定 → 播放與音訊可開啟（預設關），並可選擇目標畫質（`480p` / `720p` / `1080p`，預設 `480p`，調整後會記憶並套用於後續所有 MV）。採用 Media3 `MergingMediaSource` 零轉碼即時同步合併視訊與音訊分離軌，嚴格優先 H.264 硬體解碼與 30fps（兼顧車機效能與省流），同時完整保留原本的高音質、等化器與人聲消除。播放頁影片左上角提供「切換純音訊（同步停用視訊解碼省電）」、「等比完整／滿版填滿」與**「全螢幕 MV KTV」**按鈕；進入全螢幕後以 MV 影片為背景，疊加相框 KTV 同款同步／逐字歌詞（與相框 KTV 共用「設定 → 內容 → 歌詞」內的**中文歌詞簡轉繁**開關，預設開啟）、歌詞開關、歌詞更換、歌詞微調（`±50ms`）、原唱／伴奏人聲消除、480p–1080p 畫質快速切換、底部可拖曳進度條（含即時歌詞預覽），播放中閒置 5 秒自動隱藏控制列，切到純音訊歌曲時自動改以專輯封面為背景。開啟此設定時，App 內搜尋與首頁不受「隱藏帶影片的音樂」限制；離線或視訊串流失敗時自動無縫退回純音訊，已下載歌曲仍可正常播放。Android TV 僅在相框 KTV 切換至 MV 播放模式時啟用視訊，其餘頁面與 Android Auto 投射維持純音訊。

- **品牌與版本**：`MusicCabin` 名稱搭配黑色音樂車 Logo，統一用於啟動器、關於頁、通知與商店素材。FOSS（`com.jajafu.musiccabin`）與 GMS（`com.jajafu.musiccabin.gms`）可同時安裝、資料各自獨立；FOSS 在 App 內從 GitHub Releases 更新，GMS 手動更新。

## 核心音樂功能

上游繼承的基本音樂功能：

- 播放 YouTube Music 音樂。
- 背景播放與離線下載。
- 跳過靜音、睡眠計時、音量正常化、速度與音調調整。
- 同步歌詞與歌詞翻譯，可在歌詞選單「更換歌詞來源」。
- 搜尋歌曲、專輯、藝人與播放列表。
- 音樂庫、本機播放列表與帳號同步。
- Material 3 介面，支援亮色、暗色、全黑、動態與預設配色主題。
- 針對 Android Auto 調整版面與播放控制。

## 建置與更新

在本機建置 FOSS Release 版本：

```bash
./gradlew :app:assembleFossRelease
```

本機可用 `./gradlew :app:assembleGmsRelease` 建置能與 FOSS 並存的 GMS Release；其啟動器名稱為「MusicCabin GMS」。

GitHub Actions workflow 均為手動執行。發版 workflow 只會建置 FOSS Release APK，並將 `MusicCabin-v<version>-car.apk` 發布到本專案的 GitHub Releases。Release notes 使用 `changelog.md` 的對應版本內容。

只有 FOSS 建置啟用 App 內更新器，會檢查[本專案的 Releases](https://github.com/jajafu/MusicCabin/releases)，在 App 內直接下載符合版本的 APK（顯示進度）並開啟系統安裝器；Android 仍會要求使用者核准安裝。僅 FOSS 建置為此流程宣告 `REQUEST_INSTALL_PACKAGES` 權限，其他 variant 不會。自用 GMS 建置一律手動更新。

FOSS 使用 `com.jajafu.musiccabin`，GMS 改用 `com.jajafu.musiccabin.gms`（Debug 分別附加 `.debug`／`.gms.debug`），兩個 Release 版可同時安裝，設定、登入、下載、資料庫與權限完全分開。舊套件識別碼的 GMS 安裝不會原地升級或自動移轉資料；請以新套件識別碼及實際簽章 SHA-1 另建 Android OAuth client 後再連接 Drive。資料庫結構維持不變；後續只要同一 variant 沿用相同套件識別碼與簽章金鑰，即可直接覆蓋更新。

## 原始專案與致謝

本專案是 [Metrolist](https://github.com/MetrolistGroup/Metrolist) 的修改版本。原作者、貢獻者與版權聲明仍保留於程式碼與 [`LICENSE`](LICENSE) 中。

Metrolist 也使用了 [InnerTune](https://github.com/z-huang/InnerTune)、[OuterTune](https://github.com/DD3Boh/OuterTune)、[Better Lyrics](https://better-lyrics.boidu.dev)、[metroserver](https://github.com/MetrolistGroup/metroserver)、[MusicRecognizer](https://github.com/aleksey-saenko/MusicRecognizer) 及 [zemer-cipher](https://github.com/ZemerTeam/zemer-cipher) 等開源專案的成果。

## GPLv3 修改發布要求

本專案採用 [GNU General Public License v3.0](LICENSE) 授權。

發布修改後的程式或基於本專案產生的 APK 時，請遵守以下要求：

- 保留原作者、版權、來源、授權與免責聲明。
- 清楚標示這是修改版本，並說明修改內容。
- 提供對應原始碼，以及建置該發布版本所需的腳本或指示。
- 衍生作品必須依 GPLv3 授權發布，不得加入與授權條款衝突的限制。
- 隨發布內容提供 GPLv3 授權全文。

原始程式的版權仍屬於原作者；新增程式碼的版權則由各貢獻者保有。

## 免責聲明

本專案與 YouTube、Google LLC、Metrolist Group LLC 或其關係企業沒有任何隸屬、出資、授權、背書或其他關聯關係。

本專案中提及的商標、服務標章及其他智慧財產權均屬於各自權利人所有。
