# InvestLife - 台灣股票交易記錄 App 開發藍圖

> 最後更新：2026-04-09
> 版本：1.2

---

## 實作進度總覽

| Phase | 名稱 | 狀態 | 完成日期 |
|-------|------|------|----------|
| **Phase 1** | 基礎建設 | ✅ **已完成** | 2026-04-07 |
| **Phase 2** | 帳戶管理 | ✅ **已完成** | 2026-04-07 |
| **Phase 3** | 交易記錄 (核心) | ✅ **已完成** | 2026-04-08 |
| **Phase 4** | 持股與投資組合 | ✅ **已完成** | 2026-04-08 |
| **Phase 5** | API 報價串接（雙資料來源） | ✅ **已完成** | 2026-04-08 |
| **Phase 5.5** | 本地股票清單自動完成 | ✅ **已完成** | 2026-04-09 |
| Phase 6 | 投資現金帳戶 | ⬜ 待開始 | — |
| Phase 7 | CSV 匯入 | ⬜ 待開始 | — |
| Phase 8 | 股利追蹤 | ⬜ 待開始 | — |
| Phase 9 | 質押管理 | ⬜ 待開始 | — |
| Phase 10 | 分割 & 進階功能 | ⬜ 待開始 | — |

---

## ✅ Phase 1：基礎建設（已完成）

### Build 配置
- [x] `gradle/libs.versions.toml` — 加入 Hilt 2.59.2, Room 2.7.1, Retrofit 2.11.0, KSP 2.2.10-2.0.2, Navigation, Biometric 等依賴
- [x] `build.gradle.kts` (root) — 加入 KSP, Hilt, Room plugin
- [x] `app/build.gradle.kts` — 所有依賴 + Room schemaLocation
- [x] `gradle.properties` — 加入 `android.disallowKotlinSourceSets=false`（AGP 9 + KSP 相容）

### 資料層
- [x] `util/UuidV7.kt` — UUIDv7 產生器
- [x] `util/MoneyScale.kt` — 金額縮放工具 (×1,000,000)
- [x] `data/local/converter/Converters.kt` — Room TypeConverter
- [x] 10 個 Room Entity（UUIDv7 PK，金額以 Long ×1,000,000 存儲）：
  - `BrokerageAccountEntity`
  - `TransactionEntity`
  - `StockHoldingEntity`
  - `CashAccountEntryEntity`
  - `DividendRecordEntity`
  - `StockPledgeEntity`
  - `StockSplitEntity`
  - `StockInfoCacheEntity`
  - `AuditLogEntity`
  - `CalculationLogEntity`
- [x] 10 個 DAO（所有查詢回傳 Flow）
- [x] `InvestLifeDatabase.kt` — version 1，exportSchema = true

### Domain 層
- [x] `domain/model/TransactionType.kt` — 11 種交易類型 enum

### 日誌系統
- [x] `logging/AuditLogger.kt`
- [x] `logging/CalculationLogger.kt`
- [x] `logging/ErrorLogger.kt`

### DI
- [x] `di/AppModule.kt` — Room DB + 10 DAO providers
- [x] `di/NetworkModule.kt` — OkHttp + Retrofit
- [x] `InvestLifeApplication.kt` — @HiltAndroidApp

### UI / Navigation
- [x] `ui/theme/Color.kt` — 紅漲綠跌顏色（StockRed/StockGreen）
- [x] `presentation/navigation/Screen.kt` — 所有路由定義
- [x] `presentation/navigation/BottomNavItem.kt` — 4 個底部導航項
- [x] `presentation/navigation/InvestLifeNavGraph.kt` — NavHost
- [x] 4 個佔位畫面（總覽/持股/交易/更多）

### 安全
- [x] `security/BiometricAuthManager.kt` — 生物辨識驗證
- [x] `presentation/auth/AuthGateScreen.kt` — 驗證閘道畫面
- [x] `MainActivity.kt` — @AndroidEntryPoint + NavHost + FLAG_SECURE + 生物辨識整合

### AndroidManifest
- [x] 加入 `INTERNET` 和 `USE_BIOMETRIC` 權限
- [x] 加入 `android:name=".InvestLifeApplication"`

**驗證結果**：`./gradlew assembleDebug` → BUILD SUCCESSFUL ✅

---

## ✅ Phase 2：帳戶管理（已完成）

- [x] `domain/model/BrokerageAccount.kt` — Domain model
- [x] `domain/repository/BrokerageAccountRepository.kt` — Repository 介面
- [x] `data/repository/BrokerageAccountRepositoryImpl.kt` — Repository 實作
- [x] `data/mapper/BrokerageAccountMapper.kt`
- [x] `domain/usecase/account/` — CreateAccount, UpdateAccount, DeleteAccount, GetAccounts UseCases
- [x] `presentation/account/list/AccountListScreen.kt` + ViewModel
- [x] `presentation/account/detail/AccountDetailScreen.kt` + ViewModel（含所有費率欄位）

**2026-04-08 修補**：AccountDetailScreen 補上當初缺少的 5 個欄位 UI：dayTradeTaxRate、marginInterestRate、shortSellingFeeRate、marginRatio、shortSellingMarginRatio（ViewModel 原本已有完整邏輯，僅缺 UI）

---

## ✅ Phase 3：交易記錄（核心功能，已完成）

- [x] `domain/model/Transaction.kt` — Domain model
- [x] `domain/model/StockHolding.kt` — Domain model（Phase 4 前置）
- [x] `domain/calculator/FeeCalculator.kt`（手續費、證交稅、淨額，最低手續費從帳戶讀取）
- [x] `domain/calculator/CostBasisCalculator.kt`（加權平均法，含 SHORT_SELL 分支）
- [x] `domain/repository/TransactionRepository.kt`
- [x] `data/mapper/TransactionMapper.kt`
- [x] `data/mapper/StockHoldingMapper.kt`
- [x] `data/repository/TransactionRepositoryImpl.kt`
- [x] `di/RepositoryModule.kt` — 加入 TransactionRepository binding
- [x] `domain/usecase/transaction/TransactionUseCases.kt` — GetTransactions, GetTransactionsByAccount, GetTransaction, AddTransaction（費用計算+庫存更新+AuditLog+CalculationLog）, EditTransaction, DeleteTransaction, PreviewFee
- [x] `presentation/transaction/list/TransactionListViewModel.kt`（帳戶篩選 FilterChip）
- [x] `presentation/transaction/list/TransactionListScreen.kt`
- [x] `presentation/transaction/detail/TransactionDetailViewModel.kt`（debounce 費用預覽）
- [x] `presentation/transaction/detail/TransactionDetailScreen.kt`（11 種類型、帳戶 Dropdown、費用預覽區）
- [x] `presentation/navigation/InvestLifeNavGraph.kt` — 加入 TransactionDetail 路由

**驗證結果**：`./gradlew compileDebugKotlin` → BUILD SUCCESSFUL ✅

---

## ✅ Phase 4：持股與投資組合（已完成）

- [x] `domain/model/PortfolioSummary.kt`（含 returnRate 計算屬性，市值欄位 Phase 5 填入）
- [x] `domain/calculator/ReturnCalculator.kt`（報酬率、年化報酬率、殖利率、格式化百分比）
- [x] `domain/repository/StockHoldingRepository.kt` — Repository 介面
- [x] `data/repository/StockHoldingRepositoryImpl.kt` — Repository 實作
- [x] `domain/usecase/holding/HoldingUseCases.kt` — GetHoldings, GetHoldingsByAccount, GetHolding, GetPortfolioSummary
- [x] `di/RepositoryModule.kt` — 加入 StockHoldingRepository binding
- [x] `presentation/holding/list/HoldingListViewModel.kt`（combine 整合帳戶 + 持股 + 總覽）
- [x] `presentation/holding/list/HoldingListScreen.kt`（帳戶 FilterChip + 總覽卡片 + PullToRefreshBox）
- [x] `presentation/holding/detail/HoldingDetailViewModel.kt`（combine 持倉 + 該股交易記錄）
- [x] `presentation/holding/detail/HoldingDetailScreen.kt`（持倉數據卡片 + 交易記錄列表）
- [x] `presentation/dashboard/DashboardViewModel.kt`（combine 總覽 + 持股 + 帳戶）
- [x] `presentation/dashboard/DashboardScreen.kt`（總覽主卡片 + 帳戶摘要 + 持倉快覽 + PullToRefreshBox）
- [x] `presentation/navigation/InvestLifeNavGraph.kt` — 加入 HoldingDetail 路由

**備註**：市值與未實現損益欄位預留「—（待串接報價）」佔位符，Phase 5 完成後填入。

**驗證結果**：`./gradlew compileDebugKotlin` → BUILD SUCCESSFUL ✅

---

## ✅ Phase 5：API 報價串接（雙資料來源）（已完成）

### DI / 網路層重構
- [x] `di/qualifier/ApiQualifiers.kt` — `@OpenApiRetrofit` + `@MisApiRetrofit` 限定符
- [x] `di/NetworkModule.kt` 重構 — 雙 Retrofit 實例共用一個 OkHttpClient，掛載 RateLimitInterceptor
- [x] `data/remote/interceptor/TwseRateLimitInterceptor.kt`（同主機 **5 秒間隔**，ConcurrentHashMap 防競爭）

### 資料來源 1：TWSE OpenAPI（批次/盤後）
- [x] `data/remote/TwseOpenApiService.kt` — STOCK_DAY_ALL, BWIBBU_ALL
- [x] `data/remote/dto/StockDayAllDto.kt`
- [x] `data/remote/dto/BwibbUAllDto.kt`

### 資料來源 2：TWSE 即時報價系統（盤中即時）
- [x] `data/remote/TwseMisApiService.kt` — getStockInfo, getStockNames, getStatis
- [x] `data/remote/dto/MisStockInfoDto.kt`（含 parsedPrice/parsedChange helper）
- [x] `data/remote/dto/MisStockNamesDto.kt`
- [x] `data/remote/dto/MisStatisDto.kt`

### 領域模型
- [x] `domain/model/StockPrice.kt`（changePercent 計算屬性）
- [x] `domain/model/StockSearchResult.kt`（exCh 屬性自動產生 ex_ch 格式）
- [x] `domain/model/MarketIndex.kt`（大盤指數）

### Repository / Mapper
- [x] `domain/repository/StockPriceRepository.kt` — 介面定義
- [x] `data/mapper/StockPriceCacheMapper.kt` — MisStockItemDto/StockDayAllDto/BwibbUAllDto ↔ StockInfoCacheEntity ↔ StockPrice
- [x] `data/repository/StockPriceRepositoryImpl.kt`
  - TSE → OTC 交易所前綴自動重試策略
  - `observeStockPrices()` 回傳 Room Flow，UI 響應式更新
  - `refreshRealtimePrices()` 批次刷新（最多 20 檔/次）
  - `refreshAfterMarketData()` 兩步驟：STOCK_DAY_ALL 更新價格 → BWIBBU_ALL 補基本面
  - `searchStocks()` 直接查 MIS，不快取
  - `getMarketIndex()` 即時大盤指數
- [x] `di/RepositoryModule.kt` — 加入 StockPriceRepository binding

### UseCase
- [x] `domain/usecase/price/StockPriceUseCases.kt`
  - ObserveStockPricesUseCase, RefreshRealtimePricesUseCase, RefreshAfterMarketDataUseCase
  - SearchStocksUseCase, GetMarketIndexUseCase + 聚合類 StockPriceUseCases

### ViewModel 更新
- [x] `DashboardViewModel.kt` — 整合 flatMapLatest 動態報價 Flow + 大盤指數 + 市值/未實現損益計算
- [x] `HoldingListViewModel.kt` — 整合報價 Flow，計算篩選後市值
- [x] `HoldingDetailViewModel.kt` — 注入 StockPriceUseCases，進入頁面觸發刷新
- [x] `TransactionDetailViewModel.kt` — 加入股票搜尋自動完成（debounce 400ms + MIS getStockNames）

**驗證結果**：`./gradlew compileDebugKotlin` → BUILD SUCCESSFUL ✅（無 warning）

**設計決策**：
- Room 為 Single Source of Truth，UI 只訂閱 Room Flow，API 刷新只寫 Room
- 不實作 ETag/OkHttp Cache（TTL 策略由 Repository 控制即可，Room IS 快取）
- 無定時輪詢，採「進入頁面觸發一次 + 手動 Pull-to-Refresh」策略，節省電池

---

## ✅ Phase 5.5：本地股票清單自動完成（已完成）

### 背景
原先股票搜尋（自動完成）每次透過 MIS API `getStockNames` 即時查詢，需要網路且受 5 秒 rate limit 限制。
改為將所有上市（TSE）+ 上櫃（OTC）股票代號/名稱下載至本地 Room DB，實現離線即時自動完成。

### 資料層
- [x] `data/local/entity/StockListEntity.kt` — 輕量級股票清單 Entity（stockCode, stockName, exchange）
- [x] `data/local/dao/StockListDao.kt` — 搜尋（前綴+包含匹配）、計數、批次寫入、清空
- [x] `data/local/InvestLifeDatabase.kt` — 新增 StockListEntity、版本升至 2、MIGRATION_1_2
- [x] `data/remote/TpexOpenApiService.kt` — TPEx OpenAPI（`mopsfin_t187ap03_O`）取得上櫃股票清單
- [x] `data/remote/dto/OtcStockListDto.kt` — OTC 股票清單 DTO（SecuritiesCompanyCode, CompanyAbbreviation）

### DI 層
- [x] `di/qualifier/ApiQualifiers.kt` — 新增 `@TpexApiRetrofit` 限定符
- [x] `di/NetworkModule.kt` — 新增 TPEx Retrofit 實例（`https://www.tpex.org.tw/openapi/v1/`）+ Service
- [x] `di/AppModule.kt` — 新增 StockListDao provider、DataStore Preferences provider、Room Migration
- [x] `di/RepositoryModule.kt` — 新增 StockListRepository binding

### Domain 層
- [x] `domain/repository/StockListRepository.kt` — 介面（searchStocks, syncStockListIfNeeded）
- [x] `domain/usecase/price/StockPriceUseCases.kt` — SearchStocksUseCase 改用 StockListRepository、新增 SyncStockListUseCase

### Repository 實作
- [x] `data/repository/StockListRepositoryImpl.kt` — 核心邏輯：
  - `syncStockListIfNeeded()`：DataStore 記錄 lastSynced，7 天過期，並行下載 TSE + OTC
  - `searchStocks()`：本地優先查詢，未同步時 fallback MIS API

### 整合
- [x] `MainActivity.kt` — App 啟動時背景觸發 `syncStockListIfNeeded()`
- [x] `domain/repository/StockPriceRepository.kt` — 移除 `searchStocks()` 方法
- [x] `data/repository/StockPriceRepositoryImpl.kt` — 移除 `searchStocks()` 實作

**設計決策**：
- 獨立 `stock_list` 表（3 欄 ~2,600 筆 ~200KB），與 `stock_info_cache` 生命週期分離
- App 啟動時檢查快取，有資料且未過期則不發 API
- TSE 複用 `getStockDayAll()`、OTC 使用 TPEx `mopsfin_t187ap03_O`（不同主機，不受 rate limit 互影響）
- 搜尋策略：stockCode 前綴匹配 + stockName 包含匹配，最多 20 筆

---

## ⬜ Phase 6：投資現金帳戶

- [ ] `domain/model/CashAccountEntry.kt`
- [ ] `domain/repository/CashAccountRepository.kt`
- [ ] `data/repository/CashAccountRepositoryImpl.kt`
- [ ] 買賣時自動建立現金帳戶分錄（修改 AddTransactionUseCase）
- [ ] `presentation/cashaccount/CashAccountScreen.kt` + ViewModel（餘額、歷史、存提）

---

## ⬜ Phase 7：CSV 匯入

- [ ] `data/csv/CsvParser.kt` — 策略介面
- [ ] `data/csv/CsvParserFactory.kt` — 自動偵測券商格式
- [ ] `data/csv/DayTradeAutoMatcher.kt` — FIFO 當沖自動配對
- [ ] `data/csv/parser/GenericCsvParser.kt` — 使用者手動對應欄位
- [ ] 1-2 個券商特定解析器（元大 / 富邦）
- [ ] Big5 / UTF-8 / MS950 編碼偵測
- [ ] `presentation/transaction/import_csv/CsvImportScreen.kt` + ViewModel（預覽含當沖配對標示）
- [ ] 大檔解析：Dispatchers.Default + yield()/ensureActive()
- [ ] 批次寫入：@Insert(onConflict=REPLACE) + @Transaction
- [ ] AuditLog 記錄匯入結果

---

## ⬜ Phase 8：股利追蹤

- [ ] `domain/model/DividendRecord.kt`
- [ ] `domain/repository/DividendRepository.kt`
- [ ] `data/repository/DividendRepositoryImpl.kt`
- [ ] 手動輸入 + API 自動抓取（t187ap45_L）
- [ ] 殖利率計算整合
- [ ] 現金帳戶整合（股利入金）
- [ ] `presentation/holding/detail/HoldingDetailScreen.kt` 加入股利歷史

---

## ⬜ Phase 9：質押管理

- [ ] `domain/model/StockPledge.kt`
- [ ] `domain/repository/StockPledgeRepository.kt`
- [ ] `data/repository/StockPledgeRepositoryImpl.kt`
- [ ] `domain/usecase/pledge/CheckMaintenanceRatioUseCase.kt`
- [ ] `presentation/pledge/list/PledgeListScreen.kt` + ViewModel
- [ ] `presentation/pledge/detail/PledgeDetailScreen.kt` + ViewModel
- [ ] 維持率計算（串接即時報價）
- [ ] 維持率低於警戒值時本地通知

---

## ⬜ Phase 10：分割 & 進階功能

- [ ] `domain/model/StockSplit.kt`
- [ ] `domain/repository/StockSplitRepository.kt`
- [ ] `domain/usecase/split/ApplySplitToHoldingsUseCase.kt`（AuditLog + CalculationLog）
- [ ] `presentation/split/StockSplitScreen.kt` + ViewModel
- [ ] `presentation/report/ReportScreen.kt` + ViewModel（損益、報酬率、殖利率報表）
- [ ] 資料備份/還原
- [ ] `presentation/settings/SettingsScreen.kt` + ViewModel（含匯出計算日誌功能）

---

## 架構概覽

### 架構：MVVM + Clean Architecture
```
presentation (UI/ViewModel) → domain (UseCase/Model/Repository介面) → data (Repository實作/Room/Retrofit)
```

### 技術棧
| 項目 | 技術 |
|------|------|
| DI | Hilt 2.59.2 |
| DB | Room 2.7.1 (KSP) |
| Network | Retrofit 2.11.0 + OkHttp 4.12.0（三實例：OpenAPI + MIS 即時 + TPEx） |
| Navigation | Jetpack Navigation Compose 2.9.0 |
| Async | Kotlin Coroutines + Flow |
| Security | androidx.biometric + FLAG_SECURE |
| ID | UUIDv7 (時間排序 + 全域唯一) |
| 金額存儲 | Long (×1,000,000)，SQL 層可直接聚合 |

---

## 資料庫 Schema

### 金額存儲策略
所有金額欄位以 Long 存儲（原始值 × 1,000,000），允許 SQL 層直接 SUM/AVG/ORDER BY。

### ID 策略
所有 Entity PK 使用 UUIDv7（String），兼顧時間排序性與全域唯一性，為未來雲端同步預留。

### Entity 列表（共 11 個）
| # | Entity | 表名 |
|---|--------|------|
| 1 | BrokerageAccountEntity | brokerage_accounts |
| 2 | TransactionEntity | transactions |
| 3 | StockHoldingEntity | stock_holdings |
| 4 | CashAccountEntryEntity | cash_account_entries |
| 5 | DividendRecordEntity | dividend_records |
| 6 | StockPledgeEntity | stock_pledges |
| 7 | StockSplitEntity | stock_splits |
| 8 | StockInfoCacheEntity | stock_info_cache |
| 9 | StockListEntity | stock_list |
| 10 | AuditLogEntity | audit_logs |
| 11 | CalculationLogEntity | calculation_logs |

---

## 交易類型（11 種）

| Enum | 中文名 | 買/賣 | 當沖 | 融資 | 融券 | 稅率 |
|------|--------|-------|------|------|------|------|
| CASH_BUY | 現股買進 | 買 | - | - | - | 0.3% |
| MARGIN_BUY | 融資買進 | 買 | - | ✓ | - | 0.3% |
| SHORT_SELL | 融券賣出 | 賣 | - | - | ✓ | 0.3% |
| DAY_TRADE_SELL_CASH | 現沖賣出 | 賣 | ✓ | - | - | 0.15% |
| CASH_SELL | 現股賣出 | 賣 | - | - | - | 0.3% |
| MARGIN_SELL | 融資賣出 | 賣 | - | ✓ | - | 0.3% |
| SHORT_COVER | 融券買進 | 買 | - | - | ✓ | 0.3% |
| CASH_SELL_DAY_TRADE | 現股賣出（當沖）| 賣 | ✓ | - | - | 0.15% |
| CASH_BUY_DAY_TRADE | 現股買進（當沖）| 買 | ✓ | - | - | 0.15% |
| MARGIN_BUY_DAY_TRADE | 融資買進（當沖）| 買 | ✓ | ✓ | - | 0.15% |
| MARGIN_SELL_DAY_TRADE | 融資賣出（當沖）| 賣 | ✓ | ✓ | - | 0.15% |

---

## 計算引擎

### 手續費 (FeeCalculator)
- 公式：成交價 × 股數 × 手續費率 × 折扣
- 最低手續費：**使用者自訂**（預設 20 元）
- 無條件捨去至整數

### 成本 (CostBasisCalculator) — 加權平均法
- 買進：新均價 = (舊總成本 + 新買成本含手續費) / (舊股數 + 新股數)
- 賣出：已實現損益 = (賣價 × 股數 - 手續費 - 稅) - (均價 × 股數)

### 報酬率 (ReturnCalculator)
- 報酬率 = (現值 - 總成本) / 總成本
- 年化報酬率 = (1 + 報酬率)^(365/持有天數) - 1
- 殖利率 = 現金股利總額 / 成本

---

## 日誌系統

| 類型 | 類別 | 儲存位置 | 用途 |
|------|------|----------|------|
| 業務稽核 | AuditLogger | audit_logs 表 | 追蹤交易/帳戶/CSV匯入/分割等操作 |
| 錯誤例外 | ErrorLogger | Android Log | DB 衝突、API 429、CSV 解析失敗 |
| 計算追蹤 | CalculationLogger | calculation_logs 表 | 記錄均價/報酬率計算的輸入輸出 |

---

## 安全防護

- **生物辨識**：App 啟動 + 返回前景時強制驗證（指紋/FaceID），不支援則直接進入
- **防截圖**：`FLAG_SECURE` 防止螢幕錄影和近期 App 列表預覽

---

## 顏色慣例

**台灣股市**：紅色 = 漲/獲利，綠色 = 跌/虧損（與歐美相反）

```kotlin
StockRed   = Color(0xFFE53935)  // 漲/獲利
StockGreen = Color(0xFF43A047)  // 跌/虧損
```
