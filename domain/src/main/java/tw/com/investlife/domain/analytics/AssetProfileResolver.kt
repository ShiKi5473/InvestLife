package tw.com.investlife.domain.analytics

import androidx.compose.runtime.Immutable
import tw.com.investlife.domain.model.EtfSectorWeight
import tw.com.investlife.domain.model.EtfTopHolding
import tw.com.investlife.domain.model.FinancialConstants
import tw.com.investlife.domain.model.MarketMetadata
import tw.com.investlife.domain.model.UserMetadataOverride
import tw.com.investlife.domain.usecase.StockSymbolClassifier
import java.math.BigDecimal

enum class ResolvedAssetType {
    STOCK,
    ETF,
}

enum class EtfScope {
    BROAD_EQUITY,
    THEMATIC_SECTOR,
    BOND,
    COMMODITY,
    OTHER,
    ;

    companion object {
        fun parseOrNull(raw: String?): EtfScope? {
            val norm = raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.name == norm }
        }
    }
}

/**
 * 解析後之單一標的資產屬性與穿透成分。
 */
@Immutable
data class ResolvedAssetProfile(
    val symbol: String,
    val name: String,
    val assetType: ResolvedAssetType,
    val etfScope: EtfScope?,
    val exposureMultiplier: BigDecimal,
    val proxySymbol: String?,
    val industryName: String?,
    val isDataInsufficient: Boolean,
    val sectorWeights: List<EtfSectorWeight>,
    val topHoldings: List<EtfTopHolding>,
) {
    fun toAssetCategory(): AssetCategory = when {
        assetType == ResolvedAssetType.ETF && etfScope == EtfScope.BOND -> AssetCategory.BOND
        assetType == ResolvedAssetType.ETF -> AssetCategory.ETF
        else -> AssetCategory.STOCK
    }
}

/**
 * 資產屬性解析器（優先順序：`user_metadata_override > market_metadata > 既有代號與產業規則`）。
 *
 * - 代理代號（`proxySymbol`）最多解析一層（A → B），偵測到循環參照時視為無代理。
 * - 缺少成分資料之一般 ETF 保守視為 [EtfScope.THEMATIC_SECTOR]，避免低估個股集中度。
 */
class AssetProfileResolver(
    metadata: List<MarketMetadata> = emptyList(),
    overrides: List<UserMetadataOverride> = emptyList(),
    sectorWeights: List<EtfSectorWeight> = emptyList(),
    topHoldings: List<EtfTopHolding> = emptyList(),
) {
    private val metadataBySymbol: Map<String, MarketMetadata> =
        metadata.associateBy { normalize(it.symbol) }

    private val overridesBySymbol: Map<String, UserMetadataOverride> =
        overrides.associateBy { normalize(it.symbol) }

    private val sectorWeightsByEtf: Map<String, List<EtfSectorWeight>> =
        sectorWeights.groupBy { normalize(it.etfSymbol) }

    private val topHoldingsByEtf: Map<String, List<EtfTopHolding>> =
        topHoldings.groupBy { normalize(it.etfSymbol) }

    fun displayNameOrNull(symbol: String): String? =
        metadataBySymbol[normalize(symbol)]?.name?.trim()?.takeIf { it.isNotEmpty() }

    fun resolve(symbol: String): ResolvedAssetProfile {
        val norm = normalize(symbol)
        val meta = metadataBySymbol[norm]
        val ov = overridesBySymbol[norm]
        val name = meta?.name?.trim()?.takeIf { it.isNotEmpty() } ?: ""

        val assetType = resolveAssetType(norm, meta, ov)
        val exposureMultiplier = ov?.exposureMultiplier ?: meta?.exposureMultiplier ?: BigDecimal.ONE

        if (assetType == ResolvedAssetType.STOCK) {
            val industry = ov?.industryName?.trim()?.takeIf { it.isNotEmpty() }
                ?: meta?.industryName?.trim()?.takeIf { it.isNotEmpty() }
                ?: TaiwanAssetClassifier.legacyIndustryOrNull(norm)
            return ResolvedAssetProfile(
                symbol = norm,
                name = name,
                assetType = ResolvedAssetType.STOCK,
                etfScope = null,
                exposureMultiplier = exposureMultiplier,
                proxySymbol = null,
                industryName = industry,
                isDataInsufficient = industry == null,
                sectorWeights = emptyList(),
                topHoldings = emptyList(),
            )
        }

        val proxySymbol = resolveOneHopProxy(norm)
        val ownOverrideScope = EtfScope.parseOrNull(ov?.etfScope)
        val ownMetaScope = EtfScope.parseOrNull(meta?.etfScope)
        val proxyScope = proxySymbol?.let { proxy ->
            EtfScope.parseOrNull(overridesBySymbol[proxy]?.etfScope)
                ?: EtfScope.parseOrNull(metadataBySymbol[proxy]?.etfScope)
        }
        val etfScope = ownOverrideScope
            ?: ownMetaScope?.takeUnless { it == EtfScope.OTHER && proxyScope != null }
            ?: proxyScope
            ?: ownMetaScope
            ?: (if (StockSymbolClassifier.isBondEtf(norm)) EtfScope.BOND else null)
            ?: EtfScope.THEMATIC_SECTOR

        val resolvedWeights = proxySymbol?.let { sectorWeightsByEtf[it] }?.takeIf { it.isNotEmpty() }
            ?: sectorWeightsByEtf[norm].orEmpty()
        val resolvedHoldings = proxySymbol?.let { topHoldingsByEtf[it] }?.takeIf { it.isNotEmpty() }
            ?: topHoldingsByEtf[norm].orEmpty()

        val isDataInsufficient = etfScope != EtfScope.BOND &&
            etfScope != EtfScope.COMMODITY &&
            resolvedWeights.isEmpty() &&
            resolvedHoldings.isEmpty()

        return ResolvedAssetProfile(
            symbol = norm,
            name = name,
            assetType = ResolvedAssetType.ETF,
            etfScope = etfScope,
            exposureMultiplier = exposureMultiplier,
            proxySymbol = proxySymbol,
            industryName = null,
            isDataInsufficient = isDataInsufficient,
            sectorWeights = resolvedWeights,
            topHoldings = resolvedHoldings,
        )
    }

    private fun resolveAssetType(
        norm: String,
        meta: MarketMetadata?,
        ov: UserMetadataOverride?,
    ): ResolvedAssetType {
        if (!ov?.etfScope.isNullOrBlank() || !ov?.proxySymbol.isNullOrBlank()) {
            return ResolvedAssetType.ETF
        }
        if (!ov?.industryName.isNullOrBlank()) {
            return ResolvedAssetType.STOCK
        }
        return when (meta?.assetType?.trim()?.uppercase()) {
            "ETF" -> ResolvedAssetType.ETF
            "STOCK" -> ResolvedAssetType.STOCK
            else -> if (StockSymbolClassifier.isEtf(norm)) ResolvedAssetType.ETF else ResolvedAssetType.STOCK
        }
    }

    /**
     * 只解析一層代理（A → B）；沿原料層追蹤若發現循環參照（含自身或間接循環），回傳 null。
     */
    private fun resolveOneHopProxy(symbol: String): String? {
        val firstProxy = rawProxyOf(symbol) ?: return null
        val visited = hashSetOf(symbol)
        var current: String? = firstProxy
        while (current != null) {
            if (!visited.add(current)) {
                return null
            }
            current = rawProxyOf(current)
        }
        return firstProxy
    }

    private fun rawProxyOf(symbol: String): String? {
        val ovProxy = overridesBySymbol[symbol]?.proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (ovProxy != null) return ovProxy
        return metadataBySymbol[symbol]?.proxySymbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    }

    companion object {
        const val UNCLASSIFIED_SECTOR = "未分類"
        const val BOND_SECTOR = "債券"
        const val COMMODITY_SECTOR = "商品"
        const val INVERSE_HEDGE_SECTOR = "反向避險"

        private val RESIDUAL_WEIGHT_EPSILON = BigDecimal("0.0001")

        fun normalize(symbol: String): String = symbol.trim().uppercase()

        /**
         * 依解析後之資產屬性將金額（市值或曝險金額）依成分權重分攤至各產業分類。
         */
        fun allocateToSectors(
            profile: ResolvedAssetProfile,
            amount: BigDecimal,
            target: MutableMap<String, BigDecimal>,
        ) {
            if (amount.signum() <= 0) return
            fun add(sector: String, part: BigDecimal) {
                if (part.signum() > 0) {
                    target[sector] = (target[sector] ?: BigDecimal.ZERO).add(part)
                }
            }
            if (profile.assetType == ResolvedAssetType.STOCK) {
                add(profile.industryName ?: UNCLASSIFIED_SECTOR, amount)
                return
            }
            when (profile.etfScope) {
                EtfScope.BOND -> add(BOND_SECTOR, amount)
                EtfScope.COMMODITY -> add(COMMODITY_SECTOR, amount)
                else -> {
                    val weights = profile.sectorWeights
                    val weightSum = weights.fold(BigDecimal.ZERO) { acc, w -> acc.add(w.weight) }
                    if (weights.isEmpty() || weightSum.signum() <= 0) {
                        add(UNCLASSIFIED_SECTOR, amount)
                    } else if (weightSum > BigDecimal.ONE) {
                        weights.forEach { w ->
                            val share = amount.multiply(w.weight)
                                .divide(weightSum, FinancialConstants.DIVISION_CONTEXT)
                            add(w.sector, share)
                        }
                    } else {
                        weights.forEach { w -> add(w.sector, amount.multiply(w.weight)) }
                        val residual = BigDecimal.ONE.subtract(weightSum)
                        if (residual > RESIDUAL_WEIGHT_EPSILON) {
                            add(UNCLASSIFIED_SECTOR, amount.multiply(residual))
                        }
                    }
                }
            }
        }
    }
}
