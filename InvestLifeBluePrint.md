# InvestLife — 台股個人投資帳本與股票質押管理架構藍圖

> 最後更新：2026-12-27  
> 套件名稱：`tw.com.investlife` · Target / Compile / Min SDK：**API 36 (Android 16)**  
> 資料庫版本：**Room `version = 11`**（`exportSchema = true`，Schema 位於 `app/schemas/`）  
> 備份格式：**JSON Schema v2**（向下相容 v1）

---

## 1. 技術棧（以 `gradle/libs.versions.toml` 與 `app/build.gradle.kts` 為準）

| 類別 | 實際採用技術與版本 |
|---|---|
| 語言／建置 | Kotlin `2.3.21`、AGP `9.1.0`、KSP `2.3.14`、Gradle Kotlin DSL |
| UI 框架 | Jetpack Compose（`compose-bom:2026.06.01`）、Material 3、Material Icons Extended |
| 導覽路由 | Navigation Compose `2.9.0`（Type-Safe `@Serializable AppDestination`） |
| 依賴注入 | Hilt `2.60.1`（`hilt-navigation-compose`、`hilt-work` `1.2.0`） |
| 本機資料庫 | Room `2.7.1`（SQLite、`exportSchema = true`、正式 `Migration` 嚴禁破壞性遷移） |
| 偏好設定 | DataStore Preferences `1.1.7`（`UserPreferencesDataSource`） |
| 網路／序列化 | **Ktor Client `3.3.0`（OkHttp engine）**＋ `kotlinx-serialization-json:1.9.0` |
| 背景排程／通知 | WorkManager `2.10.1`（`Asia/Taipei` `OneTimeWork` 自我續排） |
| 圖表繪製 | Vico `2.1.3`（`vico-core`、`compose`、`compose-m3`） |
| 生物辨識鎖 | AndroidX Biometric `1.1.0`（`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`） |
| Release 壓縮 | `isMinifyEnabled = true`、`isShrinkResources = true`、`app/proguard-rules.pro` |
| 測試 | JUnit `4.13.2`、Coroutines Test `1.10.1`、Robolectric `4.16`（資料庫升級與通知）、Room Testing（`MigrationTestHelper`）；執行方式見 [TESTING.md](TESTING.md) |

---

## 2. 核心設計慣例與金融精度規範

1. **主鍵型別**：全表採用 Room `Long` 自增主鍵（`autoGenerate = true`）；不使用早期的 UUIDv7 或整數縮放設計。
2. **純 `BigDecimal` 精度**：
   - `domain/` 層所有金額、股價、股數、手續費、維持率與 XIRR 運算一律使用 `BigDecimal`，嚴禁使用 `Double` / `Float`。
   - 數值相等與零值比較統一使用 `compareTo(...) == 0` 或 `signum()`，避免受 `scale` 影響。
   - Room 透過 `RoomConverters` 將 `BigDecimal` 以 `toPlainString()` 存入 `TEXT` 欄位，確保毫釐不失真。
3. **日期與列舉儲存**：`LocalDate` 以 `epochDay`（`Long`）儲存；Enum 以 `.name` 字串儲存（ProGuard 已保留 `domain.model.**`、`domain.analytics.**` 與序列化 DTO）。
4. **多表原子寫入**：凡涉及跨表寫入或刪除（如下單撮合、配股寫入、盈餘優先拆筆提領、質押借款連同擔保品與初始撥款建立、備份還原），一律包在 `DatabaseTransactionRunner`（`RoomTransactionRunner`）之單一資料庫交易內執行。
5. **資料庫遷移鐵律**：**絕對禁止使用 `fallbackToDestructiveMigration`**。每次升級 DB 版本都必須遞增 `@Database(version = ...)`、匯出新版本 `schemas/<v>.json`、撰寫具體 `Migration`（如 `Migrations.MIGRATION_2_3`）並通過 `MigrationTest` 驗證舊資料無損。注意：`v1 → v2` 沒有定義 `Migration`，因此不支援從 v1 升級；支援的正式遷移鏈自 **v2** 起（`2 → 3 → 4 → 5 → 6 → 7 → 8 → 9 → 10 → 11`），並由 `MigrationTest` 驗證單步與鏈式升級。

---

## 3. 模組與分層目錄架構

| 模組 | 內容 | 可以依賴 |
|---|---|---|
| `:domain` | 帳務規則、計算、資料模型與 Repository 介面。純 Kotlin，不依賴 Android，可單獨編譯與測試 | 只有 coroutines、serialization 與標註 |
| `:app` | 畫面、資料庫、網路、背景工作與依賴注入 | `:domain` |
| `build-logic` | 建置外掛：只跑受影響的測試（`testAffected`） | — |

`:app` 內的依賴方向為 `ui` → `worker` → `data` → `domain`，不可反向，由 `LayerDependencyTest` 檢查；
需要反向呼叫時，在 `domain/repository` 定義介面（例如 `PledgeRiskNotificationDispatcher`）。
依賴方向一旦打破，測試會連帶用到整個 App，`testAffected` 就無法只挑少數測試。

`domain/src/main/java/tw/com/investlife/`：

```text
├── domain/
│   ├── model/                     # Account, AccountMetrics, CashFlow, Transaction, InventoryLot, TradeLotMatch, Dividend,
│   │                              # StockSplit, StockQuote, DailySnapshot, AppPreferences, FinancialConstants, PledgeModels,
│   │                              # CreditLoan, RecurringSchedule, TradingCalendar, TaipeiTime（台北時區與估值日）
│   ├── repository/                # 純介面定義（含 DatabaseTransactionRunner 與通知介面）
│   ├── math/                      # BigDecimalMath（防溢位 expOrNull/powOrNull）、XirrCalculator
│   ├── usecase/                   # 交易、費用稅負、股利分配/健保、配股、分割、質押、信貸、定期排程、帳務指標
│   ├── analytics/                 # PortfolioAnalyticsCalculator（持股走勢含日/月/季/年）、HoldingHistory（逐日持股/成本/收盤價還原）、HistoricalSnapshotBuilder、PortfolioDiagnosticsUseCase
│   ├── input/                     # 快速記帳的文字解析（LedgerIntentParser）
│   ├── ocr/                       # 對帳單截圖的解析與匯入
│   ├── ai/                        # 裝置端模型的介面、草稿轉換與數字核對
│   └── update/AppUpdate.kt
└── util/CoroutineExt.kt           # CancellationException 安全透傳、launchCatching、runSuspendCatching
```

測試共用的假 Repository 放在 `domain/src/testFixtures/`，兩個模組的測試都能使用。

`app/src/main/java/tw/com/investlife/`：

```text
├── InvestLifeApplication.kt       # Hilt + HiltWorkerFactory 入口
├── MainActivity.kt                # Fail-closed 生物辨識鎖、多工毛玻璃隱私遮罩、Edge-to-Edge
├── di/
│   ├── DatabaseModule.kt          # Room DB（invest_life.db + MIGRATION_2_3..MIGRATION_10_11）與 15 個 DAO
│   ├── DataStoreModule.kt         # Preferences DataStore 與 UserPreferencesRepository
│   ├── NetworkModule.kt           # Ktor HttpClient (OkHttp) + kotlinx.serialization Json
│   └── RepositoryModule.kt        # 介面與 Repository 實作 + DatabaseTransactionRunner 綁定
├── data/
│   ├── local/
│   │   ├── InvestLifeDatabase.kt  # version = 11，共 25 張 Entity 資料表
│   │   ├── RoomTransactionRunner.kt
│   │   ├── converter/RoomConverters.kt
│   │   ├── migration/Migrations.kt
│   │   ├── datastore/UserPreferencesDataSource.kt
│   │   ├── entity/                # 25 個 Room Entity
│   │   └── dao/                   # 15 個 DAO
│   ├── mapper/LedgerMappers.kt    # Entity <-> Domain 雙向映射
│   ├── repository/                # 16 個 RepositoryImpl；畫面要用到多張帳本資料表時，一律從 LedgerRepository 一次取得，不可分開觀察
│   ├── remote/                    # TwseClosingSyncService（TWSE + TPEx OpenAPI 同步；14:30 收盤同步時將持股當日收盤價寫入 stock_price_history）
│   ├── backup/                    # BackupModels / BackupManager (v2，含逐日收盤價與下載紀錄) / AutoImportStartupRunner
│   ├── history/                   # HistoricalPriceParser（證交所／櫃買月資料）、HistoricalMarketValueBackfillService（歷史市值回補）
│   └── update/                    # GitHubReleaseService、AppUpdateManager、ApkVerifier（App 內更新，發佈流程見 RELEASING.md）
├── security/
│   └── BiometricLockManager.kt    # 指紋 + 裝置 PIN 驗證
├── worker/
│   ├── NotificationPoster.kt      # 通知頻道與發送
│   ├── WorkScheduler.kt           # 台北時區 14:30 收盤同步與 08:30 股利提醒自我續排
│   ├── DailyClosingSyncWorker.kt  # QuoteSyncFailedException 指數退避重試
│   ├── DividendReminderWorker.kt  # 當日／明日除權息與今日入帳通知
│   ├── PledgeRiskNotifier.kt      # 盤後維持率 WARNING/CALL 與 7 天內到期提醒
│   └── HistoricalBackfillWorker.kt # 歷史市值回補背景工作與 HistoricalBackfillScheduler（KEEP、線性退避續傳）
├── util/DecimalInputUtils.kt
└── ui/
    ├── navigation/AppDestination.kt
    ├── main/                      # MainAppShell、MainViewModel
    ├── home/                      # HomeScreen、HomeViewModel、HomeUiState（淨資產／未償借款／抽屜）
    ├── account/
    │   ├── editor/                # AccountEditorScreen / ViewModel / UiState
    │   └── detail/                # AccountDetailScreen / ViewModel / Models（5 大分頁）
    │       └── tabs/              # Funds / Inventory / Realized / Dividend / Pledge
    ├── pledge/                    # PledgeOverviewScreen / PledgeOverviewViewModel（跨帳戶彙總）
    ├── input/                     # 裝置端語音辨識（OnDeviceSpeechController，只用離線語音包）
    ├── recurring/                 # RecurringScheduleScreen / ViewModel（共用定期排程管理）
    ├── analytics/                 # AnalyticsScreen / ViewModel / UiState + charts (Vico / Donut)
    ├── tools/SideToolsScreens.kt  # SettingsScreen / ProfitCalculatorScreen / StockSplitManageScreen
    ├── components/                # AppBottomSheet, MetricCard, FinancialText, PrivacyMaskableText, ProfitLossBadge
    └── theme/                     # Color, Type, Theme
```

---

## 4. 資料庫模型（Room v11，共 25 張資料表）

| 資料表 | Entity 類別 | 說明與關鍵欄位 |
|---|---|---|
| `accounts` | `AccountEntity` | 證券帳戶（`initialCapital`、`feeDiscount`、整股/零股低消、`marginRate`、`shortRate`、`shortFeeRate`、`marginLoanRatio` 預設 `0.6`、`shortDepositRatio` 預設 `0.9`、`includeInSummary`） |
| `cash_flows` | `CashFlowEntity` | 本金存入、回補提領、盈餘提領、本金提領；`groupId` 支援「盈餘優先提領」拆筆同組連動刪除 |
| `transactions` | `TransactionEntity` | 現股／融資／融券／當沖／配股交易紀錄；含 `borrowFee`、`interest`、`leverageAmount`；v11 起 `isManualLotSelection`（`true` 手動指定批次、`false` 先進先出、`NULL` 舊紀錄或開倉） |
| `inventory_lots` | `InventoryLotEntity` | 未平倉（多方與融券先賣／空方）批次與 `customSortOrder` |
| `trade_lot_matches` | `TradeLotMatchEntity` | 賣出或回補沖銷時產生之逐筆批次配對損益明細 |
| `dividends` | `DividendEntity` | 除權息紀錄（現金／股票股利、二代健保、匯費）；`stockDividendTxId` 關聯 0 成本配股交易與批次 |
| `stock_splits` | `StockSplitEntity` | 正向分割／反分割（`numerator / denominator`、`effectiveDate`），動態還原歷史持股與質押擔保股數 |
| `daily_snapshots` | `DailySnapshotEntity` | 複合主鍵 `(date, accountId)`；收盤後寫入之帳戶庫存市值、股票成本基礎與現金餘額快照；v4 起另存 `netAssetValue`、`totalLiabilities`（可為 NULL，v4 前的舊快照不回填），供投資健檢計算時間加權最大回撤；v5 起 `isEstimated` 區分實際同步與歷史回補推估快照（推估快照可整批重建，永不覆蓋實際快照） |
| `stock_quote_cache` | `StockQuoteCacheEntity` | 全市場 TWSE / TPEx 最新收盤報價與手動殖利率快取 |
| `stock_price_history` | `StockPriceHistoryEntity` | v5：複合主鍵 `(symbol, date)`；歷史收盤價快取（市場資料，外部資料包同步於手機過濾後寫入或由逐檔備援寫入） |
| `price_history_fetch_log` | `PriceHistoryFetchLogEntity` | v5：複合主鍵 `(symbol, yearMonth)`；逐月下載時間紀錄 |
| `market_metadata` | `MarketMetadataEntity` | v6：外部靜態資料包之證券中繼資料（產業別、`etfScope`、`exposureMultiplier`、`proxySymbol` 等，整包覆寫，不納入備份） |
| `etf_sector_weights` | `EtfSectorWeightEntity` | v6：複合主鍵 `(etfSymbol, sector)`；ETF 穿透產業權重（整包覆寫，不納入備份） |
| `etf_top_holdings` | `EtfTopHoldingEntity` | v6：複合主鍵 `(etfSymbol, holdingSymbol)`；ETF 前十大成分持股權重（整包覆寫，不納入備份） |
| `user_metadata_override` | `UserMetadataOverrideEntity` | v6：使用者自訂證券屬性覆寫（`symbol` PK，納入 JSON 備份） |
| `market_holidays` | `MarketHolidayEntity` | v6：官方休市日曆（`date` PK、`name`，不納入備份） |
| `bundle_file_state` | `BundleFileStateEntity` | v6：已套用外部資料包檔案的 SHA-256 紀錄（`path` PK，不納入備份） |
| `pledge_loans` | `PledgeLoanEntity` | 質押借款主檔（`accountId` CASCADE、`lender`、`loanType`、`annualRate`、`warningRatio` 預設 `150`、`callRatio` 預設 `130`、`startDate`、`maturityDate?`、`status`） |
| `pledge_collaterals` | `PledgeCollateralEntity` | 質押擔保品（`loanId` CASCADE、`source`：`ACCOUNT_INVENTORY` / `EXTERNAL`、`sourceAccountId?`、`pledgedDate`、`releasedDate?`） |
| `pledge_loan_events` | `PledgeLoanEventEntity` | 撥款（`DRAW`）／還本（`REPAY`）／付息（`INTEREST`）／手續費（`FEE`）；`affectsAccountCash` 控制是否增減帳戶現金 |
| `credit_loans` | `CreditLoanEntity` | v7：信用貸款主檔（`depositAccountId?` `SET_NULL` FK、`principal`、`originationFee`、`feeDeductedFromProceeds`、`amortization`、`gracePeriodMonths`、`termMonths`、`paymentDay`、`lockInEndDate?`、`status`；v10 起 `prepaymentMode`） |
| `credit_loan_rate_tiers` | `CreditLoanRateTierEntity` | v7：複合主鍵 `(loanId, fromPeriod)`，CASCADE FK，分段年利率 |
| `credit_loan_payments` | `CreditLoanPaymentEntity` | v7：信貸還款紀錄（`loanId` CASCADE FK、`paidDate`、`principal`、`interest`、`penalty`、`fee`、`fundSource`） |
| `recurring_schedules` | `RecurringScheduleEntity` | v8：共用定期排程（`scheduleType`: `CREDIT_LOAN_REPAYMENT` / `STOCK_DCA`、`targetId`、`daysSpec`、`holidayPolicy`、`executionMode`、`isEnabled`、`lastProcessedDate`） |
| `recurring_occurrences` | `RecurringOccurrenceEntity` | v8：複合主鍵 `(scheduleId, dueDate)`，`CASCADE` FK，`INSERT OR IGNORE` 冪等防重；含 `scheduledFor`、`status`、`resultRefId`、`calendarConfirmed` |

---

## 5. 核心會計與業務模型重點

- **交易稅負（`CalculateTradeCostUseCase` & `ExecuteTradeUseCase`）**：
  - 依實際配對沖銷批次判定台股證交稅：僅現股買進（`BUY_CASH`、`DAY_TRADE_BUY_FIRST`）且同日沖銷之股數套用 `0.15%`；跨日賣出或資券／先賣當沖（`DAY_TRADE_SHORT_SELL`）套用 `0.3%`；減半稅率適用至 `FinancialConstants.DAY_TRADE_TAX_REDUCED_UNTIL`（2027-12-31），之後恢復 `0.3%`；債券 ETF（代號 `00xxxB`，外幣計價為 `00xxxC`）免徵證交稅至 `BOND_ETF_TAX_EXEMPT_UNTIL`（2036-12-31），主動式債券 ETF（`00xxxD`）自 `ACTIVE_BOND_ETF_TAX_EXEMPT_FROM`（2027-01-01）起適用，槓桿型與反向型不適用。
- **股利分配與配股（`AllocateDividendUseCase` & `RecordStockDividendUseCase`）**：
  - 依除息前剩餘尚未賣出與已賣出比例分配已實現含息損益與庫存降成本，避免重複扣抵；配股（`STOCK_DIVIDEND`）以 0 成本建立批次入庫，已沖銷部分之配股禁止編輯／刪除。
- **融資融券現金與負債模型（`ExecuteTradeUseCase` & `CalculateAccountMetricsUseCase`）**：
  - 融資買進僅扣除自備款與費用，`leverageAmount` 計入 `marginLoanOutstanding`；融券賣出扣除保證金並將擔保價款計入 `shortCollateralReceivable`，回補計息並釋放保證金；`leverageAmount == 0` 的舊紀錄保持全額現金口徑相容。
  - 含空單帳戶之股票成本基礎 `stockCostBasis = 多單成本 - 空單成本基礎`，確保分析圖表與未實現損益一致。
- **股票質押借款與擔保限制（`CalculatePledgeStatusUseCase` & `AccountDetailViewModel`）**：
  - `cashBalance` 納入 `affectsAccountCash = true` 之 `DRAW`（+）、`REPAY` / `INTEREST` / `FEE`（-）；撥款／還本不列入 `investedCapital` 與 XIRR 外部現金流，以真實 `netAssetValue = accountPresentValue - (pledgeLoanOutstanding + marginLoanOutstanding)` 計算淨資產與報酬率；`withdrawableProfit` 扣除累計融資／質押利息與費用。
  - 現股／融資賣出及先賣當沖於 UseCase 與賣出表單雙重扣除尚未解除之 `ACCOUNT_INVENTORY` 質押股數（含分割調整），防止誤賣已質押股票。
  - 盤後同步成功（`twseOk && tpexOk` 且非休市重複日）寫入快照後觸發 `PledgeRiskNotifier`，針對低於警戒／追繳線或 7 天內到期借款發送通知。
- **信貸應繳金額（`CreditLoanScheduleCalculator`）**：
  - 攤還表依原始條件產生，不反映提前還本；自動還款、還款表單與健檢以帳上未償本金換算應繳金額，當月提前還的本金依天數計息至還款日。之後的還款方式依 `prepaymentMode`：`SHORTEN_TERM`（預設）維持每期金額、提早還清；`REDUCE_PAYMENT` 維持總期數，依剩餘本金重算每期金額。
- **安全與隱私防護**：
  - `allowBackup="false"` 並於 `full_backup_content.xml` / `data_extraction_rules.xml` 排除資料庫與設定檔；
  - `MainActivity` 採 fail-closed 非同步偏好檢查並於 `onSaveInstanceState` 保存鎖定與背景計時狀態；
  - `ProfitLossBadge`、金額欄位與 Vico 圖表 Y 軸預設套用全域隱私遮罩，遮罩時無障礙朗讀「已隱藏」；
  - `AutoImportStartupRunner` 僅限 `BuildConfig.DEBUG` 生效，匯入前自動產生復原快照並封存或記錄時間戳防重複覆寫。

---

## 6. 網路請求清單與持股代號外洩控管（決策 D2）

> **原則**：除了明確列出的例外，後續新增的 HTTP 請求**一律不得帶出任何個人持股代號**。

| 端點 / 來源 | 實作類別 | 是否帶持股代號 | 預設狀態 | 用途 |
|---|---|---|---|---|
| `openapi.twse.com.tw/v1/exchangeReport/STOCK_DAY_ALL` | `TwseClosingSyncService` | 否（全市場整批） | 啟用 | 上市每日收盤行情與快照估值 |
| `tpex.org.tw/openapi/v1/tpex_mainboard_daily_close_quotes` | `TwseClosingSyncService` | 否（全市場整批） | 啟用 | 上櫃每日收盤行情與快照估值 |
| `{DATA_BUNDLE_BASE_URL}/manifest.json`、`.csv.gz`、`metadata.json.gz`、`calendar/YYYY.json` | `StaticBundleSyncService` | 否（下載整包於手機端過濾） | 設定開關（預設關閉）；網址內建為公開的 InvestLife-data Release，可用 `local.properties` 的 `investlife.dataBundleBaseUrl` 覆寫 | 靜態資料包同步：歷史收盤、`IR0001`、產業與 ETF 成分、休市日曆 |
| `mis.twse.com.tw/stock/api/getStockInfo.jsp` | `TwseClosingSyncService` | **是（唯一允許例外）** | 盤中／收盤公布前自動刷新 | 即時盤中價更新（限持股與質押擔保標的） |
| `query1.finance.yahoo.com/v8/finance/chart/{symbol}.{TW\|TWO}` | `TwseClosingSyncService` | 是（單檔備援） | **預設關閉**（需設定頁顯式開啟） | MIS 漏失標的之最後備援報價 |
| `www.twse.com.tw/rwd/zh/exRight/TWT49U`、`www.tpex.org.tw/www/zh-tw/bulletin/exDailyQ` | `TwseClosingSyncService` | 否（查整天） | 啟用 | 除權息當日的漲跌基準價 |
| `api.github.com/repos/ShiKi5473/InvestLife/releases/latest` 與 Release 下載網址 | `GitHubReleaseService` | 否 | 啟用（可於設定頁關閉自動檢查） | 檢查與下載 App 新版本 |
| `twse.com.tw/.../STOCK_DAY` & `tpex.org.tw/.../tradingStock` | `HistoricalMarketValueBackfillService` | 是（逐檔按月） | 手動（資料包只含當月，更早的歷史一律由此回補） | 舊有逐檔歷史收盤價回補 |
