package tw.com.investlife.ui.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import tw.com.investlife.R
import tw.com.investlife.domain.model.RecurringSchedule
import tw.com.investlife.domain.model.RecurringScheduleType
import tw.com.investlife.ui.components.EmptyStateCard
import tw.com.investlife.ui.components.InvestLifeTopAppBar
import tw.com.investlife.ui.components.LoadingStateCard
import tw.com.investlife.ui.theme.InvestLifeTheme

private data class RecurringEditorTarget(
    val editing: RecurringSchedule?,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecurringScheduleScreen(
    uiState: RecurringScheduleUiState,
    onNavigateBack: () -> Unit,
    onSaveSchedule: (RecurringSchedule, () -> Unit) -> Unit,
    onToggleEnabled: (Long, Boolean) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = InvestLifeTheme.colors
    val spacing = InvestLifeTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedFilter by rememberSaveable { mutableStateOf(uiState.initialFilterType) }
    var editorTarget by remember { mutableStateOf<RecurringEditorTarget?>(null) }
    var deleteConfirmSchedule by remember { mutableStateOf<RecurringSchedule?>(null) }

    LaunchedEffect(uiState.errorMessage) {
        val msg = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onClearError()
    }

    deleteConfirmSchedule?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirmSchedule = null },
            title = { Text(stringResource(R.string.recurring_delete_desc)) },
            text = { Text(stringResource(R.string.recurring_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSchedule(target.id)
                        deleteConfirmSchedule = null
                    },
                ) {
                    Text(stringResource(R.string.common_confirm_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmSchedule = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    editorTarget?.let { target ->
        RecurringScheduleEditorSheet(
            initialSchedule = target.editing,
            defaultType = selectedFilter ?: uiState.initialFilterType ?: RecurringScheduleType.STOCK_DCA,
            defaultTargetId = uiState.initialTargetId,
            accounts = uiState.accounts,
            creditLoans = uiState.creditLoans,
            stockDirectory = uiState.stockDirectory,
            onDismiss = { editorTarget = null },
            onSave = { schedule ->
                onSaveSchedule(schedule) { editorTarget = null }
            },
        )
    }

    val filteredCards = remember(uiState.schedules, selectedFilter) {
        val filter = selectedFilter
        if (filter == null) uiState.schedules else uiState.schedules.filter { it.schedule.scheduleType == filter }
    }

    // 只有一種排程時不需要篩選
    val hasOtherTypes = remember(uiState.schedules, selectedFilter) {
        val types = uiState.schedules.map { it.schedule.scheduleType }.toSet()
        types.size > 1 || (selectedFilter != null && types.any { it != selectedFilter })
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            InvestLifeTopAppBar(
                title = stringResource(R.string.recurring_screen_title),
                onNavigateBack = onNavigateBack,
                actions = {
                    IconButton(onClick = { editorTarget = RecurringEditorTarget(editing = null) }) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.recurring_add_button),
                            tint = colors.brandAccent,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.elementSpacing,
                bottom = spacing.screenHorizontal,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.elementSpacing),
        ) {
            if (hasOtherTypes) {
                item(key = "recurring_filter_chips") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = selectedFilter == null,
                            onClick = { selectedFilter = null },
                            label = { Text(stringResource(R.string.filter_all)) },
                        )
                        FilterChip(
                            selected = selectedFilter == RecurringScheduleType.STOCK_DCA,
                            onClick = { selectedFilter = RecurringScheduleType.STOCK_DCA },
                            label = { Text(stringResource(R.string.recurring_type_dca)) },
                        )
                        FilterChip(
                            selected = selectedFilter == RecurringScheduleType.CREDIT_LOAN_REPAYMENT,
                            onClick = { selectedFilter = RecurringScheduleType.CREDIT_LOAN_REPAYMENT },
                            label = { Text(stringResource(R.string.recurring_type_credit)) },
                        )
                    }
                }
            }

            if (uiState.isLoading) {
                item(key = "recurring_loading") {
                    LoadingStateCard(message = stringResource(R.string.common_loading))
                }
            } else if (filteredCards.isEmpty()) {
                item(key = "recurring_empty") {
                    EmptyStateCard(
                        title = stringResource(R.string.recurring_empty_title),
                        description = stringResource(R.string.recurring_empty_subtitle),
                        icon = Icons.Rounded.Repeat,
                        actionLabel = stringResource(R.string.recurring_add_button),
                        onAction = { editorTarget = RecurringEditorTarget(editing = null) },
                    )
                }
            } else {
                items(
                    items = filteredCards,
                    key = { it.schedule.id },
                    contentType = { "RecurringScheduleCard" },
                ) { card ->
                    RecurringScheduleCard(
                        card = card,
                        onToggleEnabled = { enabled -> onToggleEnabled(card.schedule.id, enabled) },
                        onEdit = { editorTarget = RecurringEditorTarget(editing = card.schedule) },
                        onDelete = { deleteConfirmSchedule = card.schedule },
                    )
                }
            }
        }
    }
}
