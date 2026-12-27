# 測試與驗證

## 改完程式後跑什麼

| 情況 | 指令 | 會做什麼 |
|---|---|---|
| 平常修改 | `./gradlew testAffected` | 只跑受影響、或上次沒通過的測試類別 |
| 只改帳務規則，想先快速確認 | `./gradlew :domain:testAffected` | 同上，不編譯 App |
| 一輪完成、要併入 `main` 之前 | `./gradlew testAll` | 全部測試 |
| 改了畫面、資源或 AndroidManifest | 再加 `./gradlew :app:lintDebug` | Lint |
| 改了相依套件、`proguard-rules.pro` 或序列化格式 | 再加 `./gradlew :app:assembleRelease` | 確認縮減程式碼後仍可建置 |
| 改了 `build-logic` | 再加 `./gradlew :build-logic:test` | 測試建置外掛 |

`testAffected` 會列出這次選到的測試類別。第一次執行沒有紀錄，會跑全部。

## testAffected 如何挑選

每個測試類別都有一個指紋，內容包含測試本身、它直接或間接用到的專案類別（編譯結果）、讀取的檔案、第三方套件與 JVM 參數。
指紋和先前通過時相同就略過。因為比對的是編譯結果而不是 git 差異，常數與 inline 函式的改變也不會漏掉。
通過的紀錄存在 `.gradle/affected-tests/`，刪除後下次會全部重跑。之後同樣的程式若測試失敗，會撤銷先前的通過。

- `src/test/resources` 的檔案：重跑提到該檔名的測試；沒有任何測試提到時，全部重跑。
- 測試會讀取其他檔案時（例如資料庫結構、原始碼），要在該模組的 `affectedTests { watch(...) }` 登記。
- 用字串組合類別名稱的反射無法判斷。目前只有 Room 產生的 `_Impl`，外掛已處理。
- 只跑部分方法（`--tests` 或在 IDE 執行單一測試）時，不會記為通過。
- 取決於環境變數或當天日期的測試，程式沒有改變就不會重跑；`main` 的 CI 每次都會實際執行全部測試。

## 測試放哪裡

- **只用到 `domain` 的測試放在 `:domain`**，不需要編譯 App，也最不容易被其他修改牽動。
- 需要真正的 SQLite 或 Android 行為時，在 `:app` 使用 Robolectric（`@RunWith(AndroidJUnit4::class)`）。第一次執行會下載約 200 MB 的 Android 執行環境。
- 資料庫升級由 `MigrationTest` 驗證，屬於一般測試，不需要手機或模擬器。

## CI

| | 測試 | Lint | Release 建置 |
|---|---|---|---|
| `main` | 全部，每次實際執行 | ✓ | ✓ |
| 其他分支、外部 PR | 受影響的部分 | 改到 App 程式、資源或建置設定時 | 改到建置設定、縮減規則或 AndroidManifest 時 |
| 在 Actions 頁面對分支按 Run workflow | 全部，每次實際執行 | ✓ | ✓ |

只在分支上通過，不代表 Release 版可以建置：縮減程式碼造成的問題要到 `main` 或手動執行全部檢查時才會發現。
範圍由 [.github/scripts/ci-scope.sh](.github/scripts/ci-scope.sh) 判斷。
發佈時，如果同一個版本在 `main` 的 CI 已經通過，就不再重跑測試。
