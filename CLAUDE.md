# InvestLife

台股記帳 App（Android／Kotlin）。架構見 [InvestLifeBluePrint.md](InvestLifeBluePrint.md)，測試見 [TESTING.md](TESTING.md)，發佈見 [RELEASING.md](RELEASING.md)。

## 驗證

- 平常改完執行 `bash ./gradlew testAffected --console=plain`，只跑受影響的測試；不要每次都跑全部。
- 併入 `main` 前執行 `testAll`、`:app:lintDebug`、`:app:assembleRelease`，並等 CI 通過。
- 每個行為修正都要有單元測試。`LedgerIntentParserEvalTest` 失敗時要修正解析，不可只改預期值。

## 程式規則

- `:domain` 不依賴 Android；金額、股價與股數一律用 `BigDecimal`，不用 `Double`／`Float`。
- 日期以台北時區為準，今天用 `LocalDate.now(TAIPEI_ZONE)`，不可使用裝置時區。
- 依賴方向：`ui` → `worker` → `data` → `domain`，不可反向（`LayerDependencyTest` 會檢查）。
- 修改 Room schema 必須先取得同意，並提供 `Migration`、匯出的 `app/schemas/<版本>.json` 與 `MigrationTest`；禁止破壞性升級。
- 有 bottom sheet 的畫面，錯誤一律用 `ActionErrorDialog` 顯示。
- 介面文字放在 `strings.xml`，使用白話繁體中文；紅漲綠跌。
- 在 Windows 上 `.kt`、`.xml` 維持 CRLF 換行。

## 版本庫

- 這個 repo 是公開的：不可放入實際帳務資料、金鑰或個人資訊。
- 沒有取得同意，不修改版本號、不推標籤、不發佈。
- commit 訊息用英文，每個驗證過的改動各自 commit。
