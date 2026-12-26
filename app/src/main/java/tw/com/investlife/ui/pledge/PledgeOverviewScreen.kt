package tw.com.investlife.ui.pledge

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.PledgeLoanStatus
import tw.com.investlife.ui.account.detail.tabs.toBadgeTone
import tw.com.investlife.ui.components.BadgeTone
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.ErrorStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.components.MetricCard
import tw.com.investlife.ui.components.PrivacyMaskableText
import tw.com.investlife.ui.components.ProfitLossBadge
import tw.com.investlife.ui.theme.InvestLifeTheme
import java.time.format.DateTimeFormatter

@Composable
fun PledgeOverviewScreen(
    uiState: PledgeOverviewUiState,
    onNavigateBack: () -> Unit,
    onOpenAccountPledge: (Long) -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val isPrivacyMode = InvestLifeTheme.isPrivacyMode
    val dateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/MM/dd") }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.pledge_overview_title),
                onNavigateBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = spacing.screenHorizontal,
                vertical = spacing.elementSpacing,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            when {
                uiState.isLoading -> {
                    item(key = "overview_loading", contentType = "LoadingState") {
                        LoadingStateCard()
                    }
                }

                uiState.hasLoadError || uiState.errorMessage != null -> {
                    item(key = "overview_error", contentType = "ErrorState") {
                        ErrorStateCard(
                            title = stringResource(R.string.common_error_title),
                            message = if (uiState.hasLoadError) {
                                stringResource(R.string.pledge_load_error)
                            } else {
                                uiState.errorMessage.orEmpty()
                            },
                            actionLabel = stringResource(R.string.common_retry),
                            onAction = onRetry,
                        )
                    }
                }

                uiState.accountGroups.isEmpty() -> {
                    item(key = "overview_empty", contentType = "EmptyState") {
                        EmptyStateCard(
                            title = stringResource(R.string.pledge_empty_title),
                            description = stringResource(R.string.pledge_overview_empty),
                            icon = Icons.Rounded.Lock,
                        )
                    }
                }

                else -> {
                    item(key = "overview_hero", contentType = "OverviewHero") {
                        MetricCard(
                            title = stringResource(R.string.pledge_overview_summary_title),
                            featured = true,
                            headerTrailing = {
                                ProfitLossBadge(
                                    text = uiState.weightedMaintenanceRatioPercent?.let { "${it.toPlainString()}%" }
                                        ?: stringResource(R.string.pledge_ratio_placeholder),
                                    tone = uiState.overallRiskLevel.toBadgeTone(),
                                    isMasked = false,
                                )
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.pledge_total_outstanding),
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textSecondary,
                                    )
                                    PrivacyMaskableText(
                                        amount = uiState.totalOutstandingPrincipal,
                                        style = InvestLifeTheme.financialTypography.primaryAsset,
                                        isMasked = isPrivacyMode,
                                        prefix = "NT$ ",
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End,
                                ) {
                                    Text(
                                        text = stringResource(R.string.pledge_total_collateral_mv),
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textSecondary,
                                    )
                                    PrivacyMaskableText(
                                        amount = uiState.totalCollateralMarketValue,
                                        style = InvestLifeTheme.financialTypography.cardMetric,
                                        isMasked = isPrivacyMode,
                                        prefix = "NT$ ",
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.alertSummaries.isNotEmpty()) {
                        item(key = "overview_alerts", contentType = "AlertsCard") {
                            MetricCard(title = stringResource(R.string.pledge_alert_section_title)) {
                                uiState.alertSummaries.forEachIndexed { index, (accountName, summary) ->
                                    val loan = summary.loan
                                    val days = summary.daysToMaturity
                                    val isOverdue = days != null && days < 0L
                                    val isMaturingSoon = days != null && days in 0L..7L
                                    Surface(
                                        onClick = { onOpenAccountPledge(loan.accountId) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.Transparent,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp, horizontal = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp),
                                            ) {
                                                Text(
                                                    text = "$accountName · ${loan.lender}",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = colors.textPrimary,
                                                )
                                                val maturityText = summary.daysToMaturity?.let { d ->
                                                    val dateStr = loan.maturityDate?.format(dateFormatter).orEmpty()
                                                    when {
                                                        d < 0L -> stringResource(R.string.pledge_overdue_subtitle_format, -d, dateStr)
                                                        d <= 7L -> stringResource(R.string.pledge_maturing_days_format, d, dateStr)
                                                        else -> null
                                                    }
                                                }
                                                val detail = buildList {
                                                    summary.maintenanceRatioPercent?.let {
                                                        add(
                                                            stringResource(
                                                                R.string.pledge_maintenance_ratio_format,
                                                                it.toPlainString(),
                                                            ),
                                                        )
                                                    }
                                                    maturityText?.let { add(it) }
                                                    if (summary.missingQuoteSymbols.isNotEmpty()) {
                                                        add(
                                                            stringResource(
                                                                R.string.pledge_missing_quotes_subtitle,
                                                                summary.missingQuoteSymbols.joinToString("、"),
                                                            ),
                                                        )
                                                    }
                                                }.joinToString(" · ")
                                                if (detail.isNotEmpty()) {
                                                    Text(
                                                        text = detail,
                                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                                        color = colors.textSecondary,
                                                    )
                                                }
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                ProfitLossBadge(
                                                    text = summary.maintenanceRatioPercent?.let { "${it.toPlainString()}%" }
                                                        ?: stringResource(R.string.pledge_ratio_placeholder),
                                                    tone = summary.riskLevel.toBadgeTone(),
                                                    isMasked = false,
                                                )
                                                if (isOverdue) {
                                                    ProfitLossBadge(
                                                        text = stringResource(R.string.pledge_overdue_badge),
                                                        tone = BadgeTone.DANGER,
                                                        isMasked = false,
                                                    )
                                                } else if (isMaturingSoon) {
                                                    ProfitLossBadge(
                                                        text = stringResource(R.string.pledge_maturing_soon_badge),
                                                        tone = BadgeTone.WARNING,
                                                        isMasked = false,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (index < uiState.alertSummaries.lastIndex) {
                                        HorizontalDivider(color = colors.cardBorder)
                                    }
                                }
                            }
                        }
                    }

                    items(
                        items = uiState.accountGroups,
                        key = { grp -> "pledge_group_${grp.accountId}" },
                        contentType = { "AccountPledgeGroup" },
                    ) { grp ->
                    Surface(
                        onClick = { onOpenAccountPledge(grp.accountId) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(spacing.cardCornerRadius),
                        color = colors.cardBackground,
                        border = BorderStroke(1.dp, colors.cardBorder),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(spacing.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = grp.accountName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                )
                                ProfitLossBadge(
                                    text = grp.maintenanceRatioPercent?.let { "${it.toPlainString()}%" }
                                        ?: stringResource(R.string.pledge_ratio_placeholder),
                                    tone = grp.riskLevel.toBadgeTone(),
                                    isMasked = false,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                PrivacyMaskableText(
                                    amount = grp.totalOutstandingPrincipal,
                                    style = InvestLifeTheme.financialTypography.cardMetric,
                                    isMasked = isPrivacyMode,
                                    prefix = stringResource(R.string.pledge_overview_outstanding_prefix),
                                )
                                PrivacyMaskableText(
                                    amount = grp.totalCollateralMarketValue,
                                    style = InvestLifeTheme.financialTypography.listValue,
                                    isMasked = isPrivacyMode,
                                    prefix = stringResource(R.string.pledge_overview_collateral_prefix),
                                )
                            }
                            HorizontalDivider(color = colors.cardBorder)
                            grp.loanSummaries.forEach { summary ->
                                val loan = summary.loan
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${loan.lender} (${
                                            if (loan.status == PledgeLoanStatus.ACTIVE) {
                                                stringResource(R.string.pledge_status_active)
                                            } else {
                                                stringResource(R.string.pledge_status_closed)
                                            }
                                        })",
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        color = colors.textSecondary,
                                    )
                                    PrivacyMaskableText(
                                        amount = summary.outstandingPrincipal,
                                        style = InvestLifeTheme.financialTypography.secondaryLabel,
                                        isMasked = isPrivacyMode,
                                        prefix = "NT$ ",
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

