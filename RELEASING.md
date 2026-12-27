# 發佈新版本

在 GitHub 上按發佈按鈕，或推送 `v1.2.3` 形式的標籤後，[release.yml](.github/workflows/release.yml) 會建置已簽章的 APK，並建立 GitHub Release。
同一個版本在 `main` 的 CI 已經通過時不再重跑測試，還沒通過則會先執行全部測試。
手機上的 App 會從最新的 Release 取得更新。

## 每次發佈

1. 修改 `app/build.gradle.kts` 的 `appVersionName`，例如 `1.2.0`。
2. 在 `CHANGELOG.md` 新增同名段落 `## 1.2.0`，內容會顯示在 App 的更新提示中。
3. 合併到 `main`，等 CI 通過後，用下面其中一種方式發佈：

   - **按按鈕**：開啟 GitHub 的 Actions → Release → Run workflow，分支選 `main`，再按綠色的 Run workflow。標籤會在發佈時自動建立。
   - **推送標籤**：

     ```
     git tag v1.2.0
     git push origin v1.2.0
     ```

版本號、標籤與更新紀錄不一致，或按按鈕時該版本的標籤已經存在，工作流程會直接失敗，不會發佈。
請不要用 GitHub 的「Draft a new release」手動建立，否則會先出現沒有 APK 的 Release，工作流程最後也會因為同名的 Release 已經存在而失敗。

## 第一次設定：簽章金鑰

Android 只允許用同一把金鑰簽章的 APK 覆蓋安裝。**金鑰遺失或更換後，已安裝的 App 就無法再更新**，只能移除重裝，
因此請把金鑰檔與密碼備份在電腦以外的地方，並且不要放進版本庫（這個 repo 是公開的）。

1. 產生金鑰（使用 Android Studio 內附的 keytool；密碼會在執行時詢問，檔案放在專案資料夾以外）：

   ```powershell
   & "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore "$HOME\investlife-release.jks" -alias investlife `
     -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=InvestLife"
   ```

2. 複製金鑰檔的 Base64 內容到剪貼簿：

   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\investlife-release.jks")) | Set-Clipboard
   ```

3. 在 GitHub repo 的 Settings → Secrets and variables → Actions 新增三個 secrets：

   | 名稱 | 內容 |
   |---|---|
   | `RELEASE_KEYSTORE_BASE64` | 上一步複製的內容 |
   | `RELEASE_KEYSTORE_PASSWORD` | 產生金鑰時輸入的密碼 |
   | `RELEASE_KEY_ALIAS` | `investlife` |

## 從 Android Studio 安裝的版本換成 GitHub 版本

兩者的簽章不同，第一次必須在 App 內匯出備份、移除 App、安裝 GitHub 上的 APK，再還原備份。之後就能在 App 內直接更新。

## 安裝時的系統提示

- 第一次在 App 內更新時，系統會要求允許 InvestLife 安裝應用程式。
- Google Play Protect 可能顯示「沒有看過這個應用程式」，可選擇掃描或直接安裝。
