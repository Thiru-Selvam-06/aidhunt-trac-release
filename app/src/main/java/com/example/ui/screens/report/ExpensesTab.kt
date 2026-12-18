
package com.example.ui.screens.report

import com.example.ui.components.ReportDateFilterControl
import com.example.ui.util.ReportDateFilter
import com.example.ui.util.reportDate
import com.example.ui.util.reportDateMatches
import com.example.ui.util.FinancialFeatureAvailability
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.ExperimentalFoundationApi
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.example.ui.utils.trackFocusedField
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Agriculture
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.R
import com.example.ui.util.ReportPeriod
import com.example.data.expense.ExpenseAnalytics
import com.example.data.expense.ExpenseCategories
import kotlin.math.roundToInt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.TractorEntity
import com.example.pdf.PdfGeneratorHelper
import com.example.ui.components.ExpenseAmountPill
import com.example.ui.components.ExpenseBottomRightWaveAccent
import com.example.ui.components.ExpenseDetailFieldRow
import com.example.ui.components.ExpensePaymentSourceBadges
import com.example.ui.components.ExpenseReferenceCard
import com.example.ui.components.ExpenseSummaryBottomWaveAccent
import com.example.ui.components.buildExpenseWhatsAppMessage
import com.example.ui.components.formatInr
import com.example.ui.components.sendWhatsAppMessage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
fun getLocalizedExpenseType(type: String, isTamil: Boolean): String {
    return com.example.data.expense.ExpenseCategories.label(type, isTamil)
}
fun getLocalizedPaymentMode(mode: String, isTamil: Boolean): String {
    if (!isTamil) return mode
    return when (mode.trim().lowercase()) {
        "cash" -> "ரொக்கம்"
        "upi / gpay / phonepe" -> "UPI / ஜிபே / போன்பே"
        "bank transfer" -> "வங்கி பரிமாற்றம்"
        "credit / due" -> "கடன் பாக்கி"
        "cheque" -> "காசோலை"
        else -> mode
    }
}
val ExpenseTypes = com.example.data.expense.ExpenseCategories.builtIns
val PaymentModes = listOf(
    "Cash",
    "UPI / GPay / PhonePe",
    "Bank Transfer",
    "Credit / Due",
    "Cheque"
)
data class ExpenseVisualConfig(
    val icon: ImageVector,
    val bgColor: Color,
    val tintColor: Color
)
fun getExpenseVisualConfig(type: String): ExpenseVisualConfig {
    return when (type.lowercase().trim()) {
        "diesel" -> ExpenseVisualConfig(
            icon = Icons.Default.LocalGasStation,
            bgColor = Color(0xFFDCFCE7), // Light Emerald Green
            tintColor = Color(0xFF16A34A)
        )
        "petrol" -> ExpenseVisualConfig(
            icon = Icons.Default.Opacity,
            bgColor = Color(0xFFFEF3C7), // Light Amber
            tintColor = Color(0xFFD97706)
        )
        "repair", "spare parts" -> ExpenseVisualConfig(
            icon = Icons.Default.Build,
            bgColor = Color(0xFFF3E8FF), // Light Purple
            tintColor = Color(0xFF9333EA)
        )
        "puncture" -> ExpenseVisualConfig(
            icon = Icons.Default.DirectionsCar,
            bgColor = Color(0xFFFFEDD5), // Light Orange
            tintColor = Color(0xFFEA580C)
        )
        "oil change" -> ExpenseVisualConfig(
            icon = Icons.Default.Opacity,
            bgColor = Color(0xFFE0F2FE), // Light Sky Blue
            tintColor = Color(0xFF0284C7)
        )
        "driver bata" -> ExpenseVisualConfig(
            icon = Icons.Default.Person,
            bgColor = Color(0xFFEDE9FE), // Light Violet
            tintColor = Color(0xFF6366F1)
        )
        else -> ExpenseVisualConfig(
            icon = Icons.Default.MonetizationOn,
            bgColor = Color(0xFFF1F5F9), // Light Slate
            tintColor = Color(0xFF475569)
        )
    }
}

data class ExpenseCategoryTileData(
    val key: String,
    val name: String,
    val amount: Double,
    val percentage: Int
)

data class CategoryTileStyle(
    val icon: ImageVector,
    val iconTint: Color,
    val pillBg: Color,
    val pillText: Color,
    val baseBg: Color,
    val fillBg: Color
)

fun getCategoryTileStyle(key: String): CategoryTileStyle {
    val k = ExpenseCategories.key(key)
    return when {
        k == "diesel" -> CategoryTileStyle(
            icon = Icons.Default.LocalGasStation,
            iconTint = Color(0xFF16A34A),
            pillBg = Color(0xFF16A34A),
            pillText = Color.White,
            baseBg = Color(0xFFE8F9EE),
            fillBg = Color(0xFFA7F3D0)
        )
        k == "petrol" -> CategoryTileStyle(
            icon = Icons.Default.Opacity,
            iconTint = Color(0xFFD97706),
            pillBg = Color(0xFFFEF3C7),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFFFFBEB),
            fillBg = Color(0xFFFDE68A)
        )
        k in setOf("repair", "puncture") -> CategoryTileStyle(
            icon = Icons.Default.Build,
            iconTint = Color(0xFFA855F7),
            pillBg = Color(0xFFF3E8FF),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFFAF5FF),
            fillBg = Color(0xFFE9D5FF)
        )
        k in setOf("service", "maintenance", "oil change", "oil") -> CategoryTileStyle(
            icon = Icons.Default.Settings,
            iconTint = Color(0xFF0284C7),
            pillBg = Color(0xFFDBEAFE),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFF0F9FF),
            fillBg = Color(0xFFBFDBFE)
        )
        k in setOf("parts", "spare parts") -> CategoryTileStyle(
            icon = Icons.Default.Inventory2,
            iconTint = Color(0xFFF97316),
            pillBg = Color(0xFFFEF3C7),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFFFFBEB),
            fillBg = Color(0xFFFED7AA)
        )
        k == "driver bata" -> CategoryTileStyle(
            icon = Icons.Default.Person,
            iconTint = Color(0xFF6366F1),
            pillBg = Color(0xFFEDE9FE),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFF5F3FF),
            fillBg = Color(0xFFDDD6FE)
        )
        else -> CategoryTileStyle(
            icon = Icons.Default.MoreHoriz,
            iconTint = Color(0xFF475569),
            pillBg = Color(0xFFF1F5F9),
            pillText = Color(0xFF0F172A),
            baseBg = Color(0xFFF8FAFC),
            fillBg = Color(0xFFE2E8F0)
        )
    }
}

@Composable
fun ExpenseCategoryTileItem(
    tile: ExpenseCategoryTileData,
    tileWidth: androidx.compose.ui.unit.Dp,
    tileHeight: androidx.compose.ui.unit.Dp,
    isTamil: Boolean,
    currencySymbol: String
) {
    val tileStyle = getCategoryTileStyle(tile.key)
    val targetFraction = (tile.percentage / 100f).coerceIn(0f, 1f)
    val animatedFill = remember { Animatable(0f) }

    LaunchedEffect(targetFraction) {
        animatedFill.animateTo(
            targetValue = targetFraction,
            animationSpec = tween(
                durationMillis = 700,
                easing = FastOutSlowInEasing
            )
        )
    }

    Box(
        modifier = Modifier
            .width(tileWidth)
            .height(tileHeight)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(14.dp))
    ) {
        // Canvas drawing: Layer A (Base pastel background) & Layer B (Wave percentage fill)
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Layer A — Base: very light pastel category colour
            drawRect(color = tileStyle.baseBg)

            // Layer B — Dynamic wave fill rising from bottom
            val currentFill = animatedFill.value
            if (currentFill > 0f) {
                if (currentFill >= 1f) {
                    drawRect(color = tileStyle.fillBg)
                } else {
                    val waveAmplitude = (size.height * 0.045f).coerceIn(3.dp.toPx(), 4.5.dp.toPx())
                    val waveStartY = size.height * (1f - currentFill)
                    val wavePath = Path().apply {
                        moveTo(0f, waveStartY)
                        cubicTo(
                            size.width * 0.22f, waveStartY - waveAmplitude,
                            size.width * 0.38f, waveStartY + waveAmplitude,
                            size.width * 0.54f, waveStartY
                        )
                        cubicTo(
                            size.width * 0.72f, waveStartY + waveAmplitude,
                            size.width * 0.86f, waveStartY - waveAmplitude,
                            size.width, waveStartY
                        )
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(path = wavePath, color = tileStyle.fillBg)
                }
            }
        }

        // Layer C — Foreground card details
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = tileStyle.icon,
                    contentDescription = null,
                    tint = tileStyle.iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = tileStyle.pillBg
                ) {
                    Text(
                        text = "${tile.percentage}%",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = tileStyle.pillText,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                    )
                }
            }

            Column {
                Text(
                    text = ExpenseCategories.label(tile.name, isTamil),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = formatInr(tile.amount, currencySymbol),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF0F172A),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

enum class ExpenseScreenView {
    REPORT_LIST,
    ADD_EXPENSE,
    EDIT_EXPENSE,
    EXPENSE_DETAILS
}
@Composable
fun ExpensesTab(
    settings: AppSettingsEntity,
    expenses: List<ExpenseEntity>,
    jobs: List<JobEntryEntity> = emptyList(),
    tractors: List<TractorEntity>,
    partners: List<PartnerEntity>,
    onAddExpense: (ExpenseEntity) -> Unit,
    onUpdateExpense: (ExpenseEntity) -> Unit,
    onDeleteExpense: (ExpenseEntity) -> Unit,
    isOwner: Boolean = false,
    actorName: String = "",
    workspaceMembers: List<com.example.data.firebase.WorkspaceMember> = emptyList(),
    currentUid: String = "",
    customExpenseCategories: List<String> = emptyList(),
    onAddExpenseCategory: ((String, (String) -> Unit, (String) -> Unit) -> Unit)? = null,
    onAddExpenseConfirmed: ((ExpenseEntity, () -> Unit, (String) -> Unit) -> Unit)? = null,
    onUpdateExpenseWithBase: ((ExpenseEntity, ExpenseEntity, () -> Unit, (String) -> Unit) -> Unit)? = null,
    externalLoans: List<com.example.data.entity.ExternalLoanEntity> = emptyList(),
    onSubViewActiveChanged: (Boolean) -> Unit = {},
    pendingActions: List<com.example.data.entity.PendingOperationEntity> = emptyList()
) {
    var currentView by remember { mutableStateOf(ExpenseScreenView.REPORT_LIST) }
    var activeExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var savingExpense by remember { mutableStateOf(false) }
    var expenseSaveFailed by remember { mutableStateOf(false) }
    val effectiveActorName = actorName.ifBlank { settings.activePartnerName.ifBlank { settings.ownerName } }
    val effectiveUid = if (currentUid.isNotBlank()) currentUid else (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: "")

    LaunchedEffect(currentView) {
        onSubViewActiveChanged(currentView != ExpenseScreenView.REPORT_LIST)
    }
    DisposableEffect(Unit) {
        onDispose { onSubViewActiveChanged(false) }
    }

    // Intercept back button when in subview
    BackHandler(enabled = currentView != ExpenseScreenView.REPORT_LIST) {
        if (savingExpense) return@BackHandler
        if (currentView == ExpenseScreenView.EDIT_EXPENSE && activeExpense != null) {
            currentView = ExpenseScreenView.EXPENSE_DETAILS
        } else {
            currentView = ExpenseScreenView.REPORT_LIST
            activeExpense = null
        }
    }
    Crossfade(targetState = currentView, label = "expense_view_transition") { viewState ->
        when (viewState) {
            ExpenseScreenView.REPORT_LIST -> {
                ExpenseReportListScreen(
                    customExpenseCategories = customExpenseCategories,
                    workspaceMembers = workspaceMembers,
                    settings = settings,
                    expenses = expenses,
                    jobs = jobs,
                    tractors = tractors,
                    partners = partners,
                    onOpenAddExpense = {
                        expenseSaveFailed = false
                        activeExpense = null
                        currentView = ExpenseScreenView.ADD_EXPENSE
                    },
                    onOpenExpenseDetails = { expense ->
                        activeExpense = expense
                        currentView = ExpenseScreenView.EXPENSE_DETAILS
                    },
                    onQuickEdit = { expense ->
                        expenseSaveFailed = false
                        activeExpense = expense
                        currentView = ExpenseScreenView.EDIT_EXPENSE
                    },
                    onQuickDelete = { expense ->
                        if (!com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers) && com.example.data.auth.AuthorizationManager.canDeleteExpense(
                                expense = expense,
                                isOwner = isOwner,
                                currentActorName = effectiveActorName,
                                currentUid = effectiveUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == effectiveUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                            )) {
                            onDeleteExpense(expense)
                        }
                    },
                    isOwner = isOwner,
                    actorName = effectiveActorName,
                    currentUid = effectiveUid,
                    pendingActions = pendingActions
                )
            }
            ExpenseScreenView.ADD_EXPENSE -> {
                AddOrEditExpenseScreen(
                    workspaceMembers = workspaceMembers,
                    isEditMode = false,
                    isSaving = savingExpense,
                    saveFailed = expenseSaveFailed,
                    customExpenseCategories = customExpenseCategories,
                    onAddExpenseCategory = onAddExpenseCategory,
                    externalLoans = externalLoans,
                    initialExpense = null,
                    tractors = tractors,
                    partners = partners,
                    settings = settings,
                    isOwner = isOwner,
                    actorName = effectiveActorName,
                    currentUid = effectiveUid,
                    onBack = {
                        if (!savingExpense) {
                            currentView = ExpenseScreenView.REPORT_LIST
                            activeExpense = null
                        }
                    },
                    onSaveExpense = { newExpense ->
                        savingExpense = true
                        expenseSaveFailed = false
                        val queued = {
                            savingExpense = false
                            currentView = ExpenseScreenView.REPORT_LIST
                            activeExpense = null
                        }
                        val failed: (String) -> Unit = { savingExpense = false; expenseSaveFailed = true }
                        if (onAddExpenseConfirmed != null) onAddExpenseConfirmed(newExpense, queued, failed)
                        else { onAddExpense(newExpense); queued() }
                    }
                )
            }
            ExpenseScreenView.EDIT_EXPENSE -> {
                AddOrEditExpenseScreen(
                    workspaceMembers = workspaceMembers,
                    isEditMode = true,
                    isSaving = savingExpense,
                    saveFailed = expenseSaveFailed,
                    customExpenseCategories = customExpenseCategories,
                    onAddExpenseCategory = onAddExpenseCategory,
                    externalLoans = externalLoans,
                    initialExpense = activeExpense,
                    tractors = tractors,
                    partners = partners,
                    settings = settings,
                    isOwner = isOwner,
                    actorName = effectiveActorName,
                    currentUid = effectiveUid,
                    onBack = {
                        if (!savingExpense) currentView = if (activeExpense != null) ExpenseScreenView.EXPENSE_DETAILS else ExpenseScreenView.REPORT_LIST
                    },
                    onSaveExpense = { updatedExpense ->
                        val original = activeExpense
                        savingExpense = true
                        expenseSaveFailed = false
                        val queued = {
                            savingExpense = false
                            activeExpense = updatedExpense
                            currentView = ExpenseScreenView.EXPENSE_DETAILS
                        }
                        val failed: (String) -> Unit = { savingExpense = false; expenseSaveFailed = true }
                        if (onUpdateExpenseWithBase != null && original != null)
                            onUpdateExpenseWithBase(original, updatedExpense, queued, failed)
                        else { onUpdateExpense(updatedExpense); queued() }
                    }
                )
            }
            ExpenseScreenView.EXPENSE_DETAILS -> {
                activeExpense?.let { selected -> expenses.find { it.workspaceId == selected.workspaceId && it.id == selected.id } }?.let { expense ->
                    val canEdit = FinancialFeatureAvailability.canChangeExpense(expense) &&
                        !com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers) && com.example.data.auth.AuthorizationManager.canEditExpense(
                        expense = expense,
                        isOwner = isOwner,
                        currentActorName = effectiveActorName,
                        currentUid = effectiveUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == effectiveUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                    )
                    val canDelete = FinancialFeatureAvailability.canChangeExpense(expense) &&
                        !com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers) && com.example.data.auth.AuthorizationManager.canDeleteExpense(
                        expense = expense,
                        isOwner = isOwner,
                        currentActorName = effectiveActorName,
                        currentUid = effectiveUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == effectiveUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                    )
                    ExpenseDetailsScreen(
                        expense = expense,
                        jobs = jobs,
                        settings = settings,
                        onBack = {
                            currentView = ExpenseScreenView.REPORT_LIST
                            activeExpense = null
                        },
                        onEdit = {
                            currentView = ExpenseScreenView.EDIT_EXPENSE
                        },
                        onDelete = {
                            if (canDelete) {
                                onDeleteExpense(expense)
                                currentView = ExpenseScreenView.REPORT_LIST
                                activeExpense = null
                            }
                        },
                        canEdit = canEdit,
                        canDelete = canDelete
                    )
                } ?: run {
                    currentView = ExpenseScreenView.REPORT_LIST
                }
            }
        }
    }
}
/* =========================================================================================
   1. EXPENSE REPORT LIST SCREEN (Main Screen)
   ========================================================================================= */
@Composable
fun ExpenseReportListScreen(
    settings: AppSettingsEntity,
    expenses: List<ExpenseEntity>,
    jobs: List<JobEntryEntity> = emptyList(),
    tractors: List<TractorEntity>,
    partners: List<PartnerEntity>,
    onOpenAddExpense: () -> Unit,
    onOpenExpenseDetails: (ExpenseEntity) -> Unit,
    onQuickEdit: (ExpenseEntity) -> Unit,
    onQuickDelete: (ExpenseEntity) -> Unit,
    isOwner: Boolean = false,
    actorName: String = "",
    workspaceMembers: List<com.example.data.firebase.WorkspaceMember> = emptyList(),
    currentUid: String = "",
    customExpenseCategories: List<String> = emptyList(),
    pendingActions: List<com.example.data.entity.PendingOperationEntity> = emptyList()
) {
    val context = LocalContext.current
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    val coroutineScope = rememberCoroutineScope()
    val searchRequester = remember { BringIntoViewRequester() }
    var searchQuery by remember { mutableStateOf("") }
    var dateFilter by remember(settings.workspaceId) { mutableStateOf(ReportDateFilter()) }
    var selectedOperatorFilter by remember { mutableStateOf("All") }
    var selectedTractorFilter by remember { mutableStateOf("All") }
    var selectedTypeFilter by remember { mutableStateOf("All") }
    var selectedFundingFilter by remember(settings.workspaceId) { mutableStateOf("All") }
    var isOperatorMenuOpen by remember { mutableStateOf(false) }
    var isTractorMenuOpen by remember { mutableStateOf(false) }
    var isTypeMenuOpen by remember { mutableStateOf(false) }

    val snapshotInput = remember(
        settings,
        jobs,
        expenses,
        partners,
        workspaceMembers,
        pendingActions,
        isTamil
    ) {
        com.example.data.reporting.ReportingSnapshotInput(
            workspaceId = settings.workspaceId,
            businessName = settings.businessName,
            currency = settings.currency,
            isTamil = isTamil,
            jobs = jobs,
            expenses = expenses,
            partners = partners,
            workspaceMembers = workspaceMembers,
            pendingOperations = pendingActions
        )
    }

    val expensesSnapshot = remember(
        snapshotInput,
        dateFilter,
        searchQuery,
        selectedOperatorFilter,
        selectedTractorFilter,
        selectedTypeFilter,
        selectedFundingFilter
    ) {
        com.example.data.reporting.ReportingProjectionEngine.projectExpensesReport(
            input = snapshotInput,
            dateFilter = dateFilter,
            searchQuery = searchQuery,
            operatorFilter = selectedOperatorFilter,
            tractorFilter = selectedTractorFilter,
            typeFilter = selectedTypeFilter,
            fundingFilter = selectedFundingFilter
        )
    }

    val allFundingSummary = remember(
        snapshotInput,
        dateFilter,
        searchQuery,
        selectedOperatorFilter,
        selectedTractorFilter,
        selectedTypeFilter,
        selectedFundingFilter,
        expensesSnapshot
    ) {
        if (selectedFundingFilter == "All") {
            expensesSnapshot.expenseSummary
        } else {
            com.example.data.reporting.ReportingProjectionEngine.projectExpensesReport(
                input = snapshotInput,
                dateFilter = dateFilter,
                searchQuery = searchQuery,
                operatorFilter = selectedOperatorFilter,
                tractorFilter = selectedTractorFilter,
                typeFilter = selectedTypeFilter,
                fundingFilter = null
            ).expenseSummary
        }
    }

    // Distinct operator list for filtering: includes current user, owner, partners, and any historical operators
    val availableOperators = remember(partners, settings.activePartnerName, settings.ownerName, expenses) {
        val set = linkedSetOf<String>()
        val currentActor = settings.activePartnerName.trim()
        if (currentActor.isNotBlank()) {
            set.add(currentActor)
        }
        val ownerName = settings.ownerName.trim()
        if (ownerName.isNotBlank()) {
            set.add(ownerName)
        }
        partners.forEach { p ->
            val pName = p.name.trim()
            if (pName.isNotBlank()) set.add(pName)
        }
        expenses.forEach { exp ->
            val op = exp.operatorName.trim()
            if (op.isNotBlank()) set.add(op)
        }
        set.toList()
    }

    val filteredExpenses = expensesSnapshot.confirmedFilteredExpenses
    val totalAmount = expensesSnapshot.totalAmount
    val totalCount = expensesSnapshot.totalCount
    val avgAmount = expensesSnapshot.avgAmount
    val lowestAmount = expensesSnapshot.lowestAmount
    val highestAmount = expensesSnapshot.highestAmount

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val availableWidth = screenWidth - 32.dp
    val tileSpacing = 8.dp
    val tileWidth = ((availableWidth - (tileSpacing * 4)) / 4.35f).coerceAtLeast(68.dp)
    val tileHeight = (tileWidth / 0.94f).coerceAtLeast(72.dp)

    val analytics = remember(filteredExpenses) { ExpenseAnalytics.from(filteredExpenses) }
    val totalCharged = analytics.charged
    val categoryTiles = remember(analytics, customExpenseCategories, expenses) {
        val activeKeys = analytics.categories.map { it.key }.toSet()
        val activeList = analytics.categories.map { dist ->
            val pct = if (totalCharged > 0) ((dist.charged / totalCharged) * 100.0).roundToInt() else 0
            ExpenseCategoryTileData(
                key = dist.key,
                name = dist.name,
                amount = dist.charged,
                percentage = pct
            )
        }
        val allChoices = ExpenseCategories.choices(customExpenseCategories, expenses.map { it.expenseType })
        val remaining = allChoices
            .filter { ExpenseCategories.key(it) !in activeKeys }
            .map { name ->
                ExpenseCategoryTileData(
                    key = ExpenseCategories.key(name),
                    name = name,
                    amount = 0.0,
                    percentage = 0
                )
            }
        val combined = activeList + remaining
        if (combined.isNotEmpty()) combined else {
            ExpenseCategories.builtIns.take(6).map { name ->
                ExpenseCategoryTileData(
                    key = ExpenseCategories.key(name),
                    name = name,
                    amount = 0.0,
                    percentage = 0
                )
            }
        }
    }
    val categoryScrollState = rememberLazyListState()
    var isBreakdownExpanded by remember { mutableStateOf(false) }
    var isDateMenuOpen by remember { mutableStateOf(false) }
    var dateDialogPeriod by remember { mutableStateOf<ReportPeriod?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF9FAFB))
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("expense_report_list")
                .background(Color(0xFFF9FAFB)),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 100.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 2. 3 Stat Cards: Total Expenses, Total Entries, Avg. per Entry
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Card 1: Total Expenses
                    StatCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.AccountBalanceWallet,
                        iconBg = Color(0xFFDCFCE7),
                        iconColor = Color(0xFF16A34A),
                        containerBg = Color(0xFFF0FDF4),
                        borderColor = Color(0xFFBBF7D0),
                        title = if (isTamil) "மொத்த செலவுகள்" else "Total Expenses",
                        value = formatInr(totalAmount, settings.currency)
                    )
                    // Card 2: Total Entries
                    StatCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                        iconBg = Color(0xFFDBEAFE),
                        iconColor = Color(0xFF4F46E5),
                        containerBg = Color(0xFFEFF6FF),
                        borderColor = Color(0xFFBFDBFE),
                        title = if (isTamil) "மொத்த பதிவுகள்" else "Total Entries",
                        value = "$totalCount"
                    )
                    // Card 3: Avg. per Entry
                    StatCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.MonetizationOn,
                        iconBg = Color(0xFFFEF3C7),
                        iconColor = Color(0xFFD97706),
                        containerBg = Color(0xFFFFFBEB),
                        borderColor = Color(0xFFFDE68A),
                        title = if (isTamil) "சராசரி செலவு" else "Avg. per Entry",
                        value = formatInr(avgAmount, settings.currency)
                    )
                }
            }

            // 3. Filter Row: Date Filter Pill + Operator, Tractor, Expense Type
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. Date Filter Pill
                    Box(modifier = Modifier.weight(1.15f)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFDCFCE7),
                            border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isDateMenuOpen = true }
                                .testTag("report_date_filter")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = null,
                                    tint = Color(0xFF15803D),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = dateFilter.selectionLabel(isTamil),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = Color(0xFF15803D),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = isDateMenuOpen,
                            onDismissRequest = { isDateMenuOpen = false }
                        ) {
                            ReportPeriod.entries.forEach { period ->
                                DropdownMenuItem(
                                    text = { Text(period.label(isTamil)) },
                                    modifier = Modifier.testTag("report_period_$period"),
                                    onClick = {
                                        isDateMenuOpen = false
                                        when (period) {
                                            ReportPeriod.SPECIFIC_DATE -> {
                                                val cal = com.example.ui.util.reportCalendar(
                                                    if (dateFilter.from > 0) dateFilter.from else System.currentTimeMillis()
                                                )
                                                android.app.DatePickerDialog(
                                                    context,
                                                    { _, y, m, d ->
                                                        dateFilter = ReportDateFilter(period, com.example.ui.util.reportDay(y, m, d))
                                                    },
                                                    cal.get(Calendar.YEAR),
                                                    cal.get(Calendar.MONTH),
                                                    cal.get(Calendar.DAY_OF_MONTH)
                                                ).show()
                                            }
                                            ReportPeriod.MONTH_YEAR, ReportPeriod.CUSTOM_RANGE -> {
                                                dateDialogPeriod = period
                                            }
                                            else -> {
                                                dateFilter = ReportDateFilter(period)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // 2. Operator Filter
                    FilterDropdownButton(
                        modifier = Modifier.weight(0.95f),
                        icon = Icons.Default.Person,
                        iconTint = Color(0xFF16A34A),
                        label = if (isTamil) "இயக்குநர்" else "Operator",
                        selectedValue = if (selectedOperatorFilter == "All") (if (isTamil) "அனைத்தும்" else "All") else selectedOperatorFilter,
                        isOpen = isOperatorMenuOpen,
                        onToggle = { isOperatorMenuOpen = !isOperatorMenuOpen },
                        onDismiss = { isOperatorMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isTamil) "அனைத்து இயக்குநர்கள்" else "All Operators", fontWeight = if (selectedOperatorFilter == "All") FontWeight.Bold else FontWeight.Normal) },
                            onClick = {
                                selectedOperatorFilter = "All"
                                isOperatorMenuOpen = false
                            }
                        )
                        availableOperators.forEach { opName ->
                            DropdownMenuItem(
                                text = { Text(opName) },
                                onClick = {
                                    selectedOperatorFilter = opName
                                    isOperatorMenuOpen = false
                                }
                            )
                        }
                    }

                    // 3. Tractor Filter
                    FilterDropdownButton(
                        modifier = Modifier.weight(0.95f),
                        icon = Icons.Default.Agriculture,
                        iconTint = Color(0xFF16A34A),
                        label = if (isTamil) "டிராக்டர்" else "Tractor",
                        selectedValue = if (selectedTractorFilter == "All") (if (isTamil) "அனைத்தும்" else "All") else selectedTractorFilter,
                        isOpen = isTractorMenuOpen,
                        onToggle = { isTractorMenuOpen = !isTractorMenuOpen },
                        onDismiss = { isTractorMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isTamil) "அனைத்து டிராக்டர்கள்" else "All Fleet", fontWeight = if (selectedTractorFilter == "All") FontWeight.Bold else FontWeight.Normal) },
                            onClick = {
                                selectedTractorFilter = "All"
                                isTractorMenuOpen = false
                            }
                        )
                        tractors.forEach { tractor ->
                            DropdownMenuItem(
                                text = { Text(tractor.label) },
                                onClick = {
                                    selectedTractorFilter = tractor.label
                                    isTractorMenuOpen = false
                                }
                            )
                        }
                    }

                    // 4. Expense Type Filter
                    FilterDropdownButton(
                        modifier = Modifier.weight(0.95f),
                        icon = Icons.Default.Tag,
                        iconTint = Color(0xFF16A34A),
                        label = if (isTamil) "வகை" else "Type",
                        selectedValue = if (selectedTypeFilter == "All") (if (isTamil) "அனைத்தும்" else "All") else getLocalizedExpenseType(selectedTypeFilter, isTamil),
                        isOpen = isTypeMenuOpen,
                        onToggle = { isTypeMenuOpen = !isTypeMenuOpen },
                        onDismiss = { isTypeMenuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (isTamil) "அனைத்து வகைகள்" else "All Types", fontWeight = if (selectedTypeFilter == "All") FontWeight.Bold else FontWeight.Normal) },
                            onClick = {
                                selectedTypeFilter = "All"
                                isTypeMenuOpen = false
                            }
                        )
                        com.example.data.expense.ExpenseCategories.choices(emptyList(), expenses.map { it.expenseType }).forEach { type ->
                            DropdownMenuItem(
                                text = { Text(getLocalizedExpenseType(type, isTamil)) },
                                onClick = {
                                    selectedTypeFilter = type
                                    isTypeMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }

            // 4. Search Description Field
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(if (isTamil) "விவரம், வகை, இயக்குநர் மூலம் தேடுக..." else "Search description, type, operator...", fontSize = 13.sp, color = Color(0xFF9CA3AF)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = Color(0xFF9CA3AF),
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = if (isTamil) "அழி" else "Clear",
                                    tint = Color(0xFF9CA3AF),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF072D18),
                        unfocusedBorderColor = Color(0xFFE5E7EB),
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .trackFocusedField(searchRequester, coroutineScope)
                        .testTag("expense_search_bar")
                )
            }

            // 4.5 Funding Source Filter & Breakdown Chips
            item {
                val fundingChips = listOf(
                    Triple("All", if (isTamil) "அனைத்தும்" else "All", allFundingSummary.combinedOperating.netAmount),
                    Triple("BUSINESS", if (isTamil) "வணிகச் செலவு" else "Business Paid", allFundingSummary.businessPaid.netAmount),
                    Triple("PERSONAL", if (isTamil) "நான் செலுத்தியது" else "I Paid", allFundingSummary.personallyFundedIPaid.netAmount),
                    Triple("EXTERNAL_LOAN", if (isTamil) "கடன் வழி" else "Loan Funded", allFundingSummary.loanFunded.netAmount)
                )
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(fundingChips, key = { it.first }) { (key, title, bucketAmount) ->
                        val selected = selectedFundingFilter == key
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) Color(0xFF072D18) else Color.White,
                            border = BorderStroke(1.dp, if (selected) Color(0xFF072D18) else Color(0xFFE5E7EB)),
                            modifier = Modifier
                                .clickable { selectedFundingFilter = key }
                                .testTag("expense_funding_chip_$key")
                        ) {
                            Text(
                                text = "$title (${formatInr(bucketAmount, settings.currency)})",
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color.White else Color(0xFF334155),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if (expensesSnapshot.excludedPendingCount > 0) {
                item {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFFFBEB),
                        border = BorderStroke(1.dp, Color(0xFFFDE68A)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("expense_pending_disclosure")
                    ) {
                        Text(
                            text = if (isTamil) {
                                "${expensesSnapshot.excludedPendingCount} நிலுவை/நிராகரிக்கப்பட்ட செலவு(கள்) (${formatInr(expensesSnapshot.excludedPendingAmount, settings.currency)}) உறுதிப்படுத்தப்பட்ட கூட்டுத்தொகையில் சேர்க்கப்படவில்லை."
                            } else {
                                "${expensesSnapshot.excludedPendingCount} pending/rejected expense(s) (${formatInr(expensesSnapshot.excludedPendingAmount, settings.currency)}) excluded from confirmed totals."
                            },
                            fontSize = 11.5.sp,
                            color = Color(0xFF92400E),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // 5. Expense Breakdown — Compact 4-Tile Row with Dynamic Vertical Fill
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { isBreakdownExpanded = !isBreakdownExpanded }
                        ) {
                            Icon(
                                imageVector = Icons.Default.PieChart,
                                contentDescription = null,
                                tint = Color(0xFF15803D),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isTamil) "செலவுப் பகுப்பாய்வு" else "Expense Breakdown",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                        }
                        Text(
                            text = "${if (isTamil) "மொத்தம்: " else "Total: "}${formatInr(totalAmount, settings.currency)}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A)
                        )
                    }

                    // Horizontal 4-tile view with partial 5th tile affordance
                    LazyRow(
                        state = categoryScrollState,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(tileSpacing)
                    ) {
                        items(categoryTiles, key = { it.key }) { tile ->
                            ExpenseCategoryTileItem(
                                tile = tile,
                                tileWidth = tileWidth,
                                tileHeight = tileHeight,
                                isTamil = isTamil,
                                currencySymbol = settings.currency
                            )
                        }
                    }

                    // Pager indicator dots
                    if (categoryTiles.size > 4) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isSecondPage = categoryScrollState.firstVisibleItemIndex > 1
                            Box(
                                modifier = Modifier
                                    .size(width = if (!isSecondPage) 16.dp else 6.dp, height = 6.dp)
                                    .clip(CircleShape)
                                    .background(if (!isSecondPage) Color(0xFF072D18) else Color(0xFFCBD5E1))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(width = if (isSecondPage) 16.dp else 6.dp, height = 6.dp)
                                    .clip(CircleShape)
                                    .background(if (isSecondPage) Color(0xFF072D18) else Color(0xFFCBD5E1))
                            )
                        }
                    }

                    // Optional deep analytics breakdown
                    if (isBreakdownExpanded) {
                        Spacer(modifier = Modifier.height(8.dp))
                        com.example.ui.components.ExpenseAnalyticsCard(filteredExpenses, isTamil)
                    }
                }
            }

            // 6. Expense Entries Section Header + Immediately Discoverable PDF / Excel Export
            item {
                var showExpensesPdfDialog by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                            contentDescription = null,
                            tint = Color(0xFF15803D),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isTamil) "செலவுப் பதிவுகள்" else "Expense Entries",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0F172A),
                            maxLines = 1
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showExpensesPdfDialog = true },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("btn_export_expenses_pdf")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ReceiptLong,
                                contentDescription = "Export PDF or Excel",
                                tint = Color(0xFFDC2626),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "PDF / Excel",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = onOpenAddExpense,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF072D18)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("btn_add_expense_top")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (isTamil) "சேர்க்க" else "Add",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (showExpensesPdfDialog) {
                    val filterDesc = remember(
                        dateFilter,
                        selectedOperatorFilter,
                        selectedTractorFilter,
                        selectedTypeFilter,
                        selectedFundingFilter,
                        isTamil
                    ) {
                        listOf(
                            dateFilter.selectionLabel(isTamil),
                            "Operator: $selectedOperatorFilter",
                            "Tractor: $selectedTractorFilter",
                            "Type: $selectedTypeFilter",
                            "Funding: $selectedFundingFilter"
                        ).joinToString(" • ")
                    }
                    fun buildExpensesPdf() = PdfGeneratorHelper.generateExpensesReportPdf(
                        context = context,
                        settings = settings,
                        expenses = filteredExpenses,
                        filterDescription = filterDesc,
                        expensesSnapshot = expensesSnapshot
                    )
                    fun buildExpensesExcel() = com.example.excel.ExcelGeneratorHelper.generateExpensesReportExcel(
                        context = context,
                        settings = settings,
                        expenses = filteredExpenses,
                        filterDescription = filterDesc,
                        expensesSnapshot = expensesSnapshot
                    )
                    com.example.ui.components.PdfOptionsDialog(
                        title = if (isTamil) "செலவு அறிக்கை (PDF / Excel)" else "Expenses Report (PDF / Excel)",
                        subtitle = if (isTamil) "செலவு அறிக்கையை PDF அல்லது Excel (.xlsx) ஆக பகிரவும் / சேமிக்கவும்" else "Share or download expenses report as PDF or Excel (.xlsx)",
                        isTamil = isTamil,
                        onSharePdf = {
                            buildExpensesPdf()?.let {
                                PdfGeneratorHelper.sharePdf(context, it, "Expenses Report - ${settings.businessName}")
                            }
                            showExpensesPdfDialog = false
                        },
                        onDownloadPdf = {
                            buildExpensesPdf()?.let {
                                val displayName = "Expenses_Report_${settings.businessName.ifBlank { "Business" }}_${System.currentTimeMillis()}"
                                PdfGeneratorHelper.downloadPdfToDownloads(context, it, displayName, isTamil)
                            }
                            showExpensesPdfDialog = false
                        },
                        onShareExcel = {
                            buildExpensesExcel()?.let {
                                com.example.excel.ExcelGeneratorHelper.shareExcel(context, it, "Expenses Report (.xlsx) - ${settings.businessName}")
                            }
                            showExpensesPdfDialog = false
                        },
                        onDownloadExcel = {
                            buildExpensesExcel()?.let {
                                val displayName = "Expenses_Report_${settings.businessName.ifBlank { "Business" }}_${System.currentTimeMillis()}"
                                com.example.excel.ExcelGeneratorHelper.downloadExcelToDownloads(context, it, displayName, isTamil)
                            }
                            showExpensesPdfDialog = false
                        },
                        onDismiss = { showExpensesPdfDialog = false }
                    )
                }
            }
        // Expense List Items or Empty State
        if (filteredExpenses.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(Color(0xFFE5E7EB))),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ReceiptLong,
                            contentDescription = null,
                            tint = Color(0xFF9CA3AF),
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (isTamil) "செலவுப் பதிவுகள் ஏதும் இல்லை" else "No expenses found",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF374151)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isTamil) "புதிய செலவை பதிவு செய்ய மேலே உள்ள '+ செலவு சேர்க்க' பொத்தானைத் தட்டவும்" else "Tap '+ Add Expense' above to record a new expense",
                            fontSize = 12.sp,
                            color = Color(0xFF6B7280),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(filteredExpenses, key = { it.id }) { expense ->
                val canEdit = FinancialFeatureAvailability.canChangeExpense(expense) &&
                        !com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers) && com.example.data.auth.AuthorizationManager.canEditExpense(
                    expense = expense,
                    isOwner = isOwner,
                    currentActorName = actorName,
                    currentUid = currentUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == currentUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                )
                val canDelete = FinancialFeatureAvailability.canChangeExpense(expense) &&
                        !com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers) && com.example.data.auth.AuthorizationManager.canDeleteExpense(
                    expense = expense,
                    isOwner = isOwner,
                    currentActorName = actorName,
                    currentUid = currentUid, role = com.example.data.auth.RoleUtils.normalizeRole(workspaceMembers.firstOrNull { it.uid == currentUid && it.workspaceId == settings.workspaceId && it.status.equals("active", true) }?.role)
                )
                ExpenseListItemRow(
                    expense = expense,
                    jobs = jobs,
                    currency = settings.currency,
                    isTamil = isTamil,
                    onClick = { onOpenExpenseDetails(expense) },
                    onEdit = { onQuickEdit(expense) },
                    onDelete = { onQuickDelete(expense) },
                    onShare = {
                        val shareText = buildExpenseWhatsAppMessage(expense, settings.businessName, isTamil)
                        sendWhatsAppMessage(context, null, shareText)
                    },
                    canEdit = canEdit,
                    canDelete = canDelete,
                    isArchived = com.example.data.auth.ArchivedRecordAuthorization.isReadOnly(expense.workspaceId, expense.createdByUid, expense.expenseForUid, workspaceMembers)
                )
            }
        }
        // Footer Summary: Lowest Expense & Highest Expense
        if (filteredExpenses.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(Color(0xFFE5E7EB))),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (isTamil) "குறைந்தபட்ச செலவு" else "Lowest Expense",
                                fontSize = 11.5.sp,
                                color = Color(0xFF4B5563),
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatInr(lowestAmount, settings.currency),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF16A34A)
                            )
                        }
                        Divider(
                            modifier = Modifier
                                .height(32.dp)
                                .width(1.dp),
                            color = Color(0xFFE5E7EB)
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (isTamil) "அதிகபட்ச செலவு" else "Highest Expense",
                                fontSize = 11.5.sp,
                                color = Color(0xFF4B5563),
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatInr(highestAmount, settings.currency),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFDC2626)
                            )
                        }
                    }
                }
            }
        }
    }

    dateDialogPeriod?.let { period ->
        val initial = remember(dateFilter, period) {
            val (istY, istM, istD) = com.example.data.reporting.ReportTimeZone.currentDate()
            dateFilter.takeIf { it.period == period }
                ?: ReportDateFilter(period, com.example.ui.util.reportDay(istY, istM - 1, istD))
        }
        com.example.ui.components.ReportPeriodDialog(
            initial = initial,
            isTamil = isTamil,
            onDismiss = { dateDialogPeriod = null },
            onApply = {
                dateFilter = it
                dateDialogPeriod = null
            }
        )
    }
}
}
/* =========================================================================================
   Filter Dropdown Button Component
   ========================================================================================= */
@Composable
fun FilterDropdownButton(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    iconTint: Color,
    label: String,
    selectedValue: String,
    isOpen: Boolean,
    onToggle: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    val isFiltered = selectedValue != "All" && selectedValue.isNotBlank()
    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (isFiltered) Color(0xFFF0FDF4) else Color.White,
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(if (isFiltered) Color(0xFF072D18) else Color(0xFFE5E7EB))
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isFiltered) Color(0xFF072D18) else iconTint,
                    modifier = Modifier.size(15.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        fontSize = 9.5.sp,
                        color = Color(0xFF6B7280),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = selectedValue,
                            fontSize = 10.5.sp,
                            fontWeight = if (isFiltered) FontWeight.Bold else FontWeight.SemiBold,
                            color = if (isFiltered) Color(0xFF072D18) else Color(0xFF111827),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = Color(0xFF9CA3AF),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        DropdownMenu(
            expanded = isOpen,
            onDismissRequest = onDismiss
        ) {
            content()
        }
    }
}
/* =========================================================================================
   Stat Card Component
   ========================================================================================= */
@Composable
fun StatCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    iconBg: Color,
    iconColor: Color,
    containerBg: Color = Color.White,
    borderColor: Color = Color(0xFFE5E7EB),
    title: String,
    value: String
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = containerBg),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(iconBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconColor,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = title,
                    fontSize = 11.sp,
                    color = Color(0xFF475569),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = value,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
/* =========================================================================================
   Expense List Item Row
   ========================================================================================= */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpenseListItemRow(
    expense: ExpenseEntity,
    jobs: List<JobEntryEntity> = emptyList(),
    currency: String,
    isTamil: Boolean = false,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    canEdit: Boolean = true,
    canDelete: Boolean = true,
    isArchived: Boolean = false
) {
    var isMenuExpanded by remember { mutableStateOf(false) }
    val visualConfig = getExpenseVisualConfig(expense.expenseType)

    val linkedJob = jobs.find { it.workspaceId == expense.workspaceId && it.id == expense.relatedJobId }
    val linkedCustomerName = linkedJob?.customerName?.ifBlank { null }
        ?: if (expense.description.startsWith("Expense for ") && expense.description.contains("'s job")) {
            expense.description.removePrefix("Expense for ").substringBefore("'s job")
        } else null
    val hasDisplayDescription = expense.description.isNotBlank() &&
        (linkedCustomerName == null || !expense.description.startsWith("Expense for "))

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (isArchived) Color(0xFFE9E9E9) else Color.White),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("expense_item_${expense.id}")
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            ExpenseBottomRightWaveAccent(
                modifier = Modifier.matchParentSize(),
                waveColor = if (isArchived) Color(0xFFD1D5DB).copy(alpha = 0.45f) else Color(0xFFDCFCE7).copy(alpha = 0.72f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left Category Rounded Mint-Green Square Icon Box
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFDCFCE7)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = visualConfig.icon,
                        contentDescription = getLocalizedExpenseType(expense.expenseType, isTamil),
                        tint = Color(0xFF16A34A),
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                // Content Column with subtle thin vertical divider on the left
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .drawBehind {
                            val strokePx = 1.dp.toPx()
                            val insetY = 2.dp.toPx()
                            drawLine(
                                color = Color(0xFFE2E8F0),
                                start = Offset(0f, insetY),
                                end = Offset(0f, size.height - insetY),
                                strokeWidth = strokePx
                            )
                        }
                        .padding(start = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Header row: Category (+ linked customer / tractor) on left, Amount Pill + Overflow Menu on right
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = getLocalizedExpenseType(expense.expenseType, isTamil),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (linkedCustomerName != null) {
                                Text(
                                    text = if (isTamil) "வாடிக்கையாளர்: $linkedCustomerName" else "For: $linkedCustomerName",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF15803D),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (expense.tractorLabel.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Agriculture,
                                        contentDescription = null,
                                        tint = Color(0xFF64748B),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = expense.tractorLabel,
                                        fontSize = 13.sp,
                                        color = Color(0xFF475569),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            ExpenseAmountPill(
                                amountText = formatInr(expense.amount, currency),
                                fontSizeSp = 15f
                            )
                            Box {
                                IconButton(
                                    onClick = { isMenuExpanded = true },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("btn_expense_menu_${expense.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "Options",
                                        tint = Color(0xFF64748B),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = isMenuExpanded,
                                    onDismissRequest = { isMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = Color(0xFF072D18)) },
                                        text = { Text(if (isTamil) "விவரங்களைக் காண்க" else "View Details") },
                                        onClick = {
                                            isMenuExpanded = false
                                            onClick()
                                        }
                                    )
                                    if (canEdit) {
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = Color(0xFF2563EB)) },
                                            text = { Text(if (isTamil) "செலவைத் திருத்து" else "Edit Expense") },
                                            onClick = {
                                                isMenuExpanded = false
                                                onEdit()
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, tint = Color(0xFF16A34A)) },
                                        text = { Text(if (isTamil) "வாட்ஸ்அப்பில் பகிர்க" else "Share WhatsApp") },
                                        onClick = {
                                            isMenuExpanded = false
                                            onShare()
                                        }
                                    )
                                    if (canDelete) {
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFDC2626)) },
                                            text = { Text(if (isTamil) "நீக்கு" else "Delete", color = Color(0xFFDC2626)) },
                                            onClick = {
                                                isMenuExpanded = false
                                                onDelete()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Payment detail badges + Formatted Date & Time (wraps cleanly on narrow screens / Tamil / high fontScale)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ExpensePaymentSourceBadges(
                            paidBy = expense.paidBy,
                            paidByPartner = expense.paidByPartner,
                            fundingSource = expense.fundingSource,
                            isTamil = isTamil,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        Row(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CalendarToday,
                                contentDescription = null,
                                tint = Color(0xFF64748B),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = reportDate(expense.dateTimestamp, isTamil, "dd MMM yyyy, hh:mm a"),
                                fontSize = 11.5.sp,
                                color = Color(0xFF64748B),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Description row (preserves empty-value & auto-generated customer-note suppression)
                    if (hasDisplayDescription) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocalOffer,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = expense.description,
                                fontSize = 12.sp,
                                color = Color(0xFF64748B),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
/* =========================================================================================
   2. ADD / EDIT EXPENSE SCREEN
   ========================================================================================= */
@Composable
fun AddOrEditExpenseScreen(
    isEditMode: Boolean,
    initialExpense: ExpenseEntity?,
    tractors: List<TractorEntity>,
    partners: List<PartnerEntity>,
    settings: AppSettingsEntity,
    isOwner: Boolean = false,
    actorName: String = "",
    workspaceMembers: List<com.example.data.firebase.WorkspaceMember> = emptyList(),
    currentUid: String = "",
    onBack: () -> Unit,
    onSaveExpense: (ExpenseEntity) -> Unit,
    customExpenseCategories: List<String> = emptyList(),
    onAddExpenseCategory: ((String, (String) -> Unit, (String) -> Unit) -> Unit)? = null,
    isSaving: Boolean = false,
    saveFailed: Boolean = false,
    externalLoans: List<com.example.data.entity.ExternalLoanEntity> = emptyList()
) {
    val context = LocalContext.current
    val isTamil = settings.language.equals("TA", ignoreCase = true)

    val eligibleMembers = workspaceMembers.filter { it.workspaceId == settings.workspaceId && it.uid.isNotBlank() && it.status.equals("active", true) && (isOwner || it.uid == currentUid) }
    val hasPartnership = com.example.ui.util.rememberBusinessPartnership(settings.workspaceId, workspaceMembers)
    val targetLabels = eligibleMembers.associateBy { "${it.displayName.orEmpty().ifBlank { "Member" }} (${com.example.data.auth.RoleUtils.getRoleDisplayName(com.example.ui.util.businessDisplayRole(it.role, hasPartnership), isTamil)} · ${it.phoneNumber.orEmpty().takeLast(4).ifBlank { it.uid.takeLast(4) }})" }
    val operatorOptions = targetLabels.keys.toList()
    var selectedTargetUid by remember(initialExpense, currentUid) { mutableStateOf(initialExpense?.expenseForUid?.takeIf { it.isNotBlank() } ?: currentUid) }

    // Operator Default: If creating a new expense, default to whoever is logged in
    val defaultOperatorName = remember(initialExpense, currentUid, targetLabels, settings.activePartnerName, settings.ownerName, operatorOptions, isOwner, actorName) {
        if (initialExpense != null) {
            initialExpense.operatorName
        } else if (targetLabels.values.any { it.uid == currentUid }) {
            targetLabels.entries.first { it.value.uid == currentUid }.key
        } else if (!isOwner) {
            val currentActor = actorName.ifBlank { settings.activePartnerName.trim() }
            operatorOptions.firstOrNull() ?: currentActor
        } else {
            val currentActor = actorName.ifBlank { settings.ownerName.trim().ifBlank { settings.activePartnerName.trim() } }
            val matchedOption = operatorOptions.find { it.startsWith(currentActor, ignoreCase = true) }
            matchedOption ?: operatorOptions.firstOrNull() ?: currentActor
        }
    }
    var selectedTimestamp by remember { mutableLongStateOf(initialExpense?.dateTimestamp ?: System.currentTimeMillis()) }
    var selectedType by remember { mutableStateOf(initialExpense?.expenseType ?: "Diesel") }
    var selectedOperator by remember { mutableStateOf(defaultOperatorName) }
    var selectedTractor by remember {
        mutableStateOf(initialExpense?.tractorLabel ?: tractors.firstOrNull()?.label ?: "")
    }
    var amountText by remember { mutableStateOf(initialExpense?.amount?.let(com.example.data.expense.ExpenseAmountInput::format) ?: "") }
    var descriptionText by remember { mutableStateOf(initialExpense?.description ?: "") }
    var selectedWhoPaid by remember(initialExpense) {
        mutableStateOf(
            when {
                initialExpense?.fundingSource.equals("EXTERNAL_LOAN", true) ||
                    initialExpense?.paidBy.equals("Loan Funded", true) -> "Loan Funded"
                else -> initialExpense?.paidBy?.ifBlank { "I Paid" } ?: "I Paid"
            }
        )
    }
    val availableDirectLoans = remember(externalLoans, initialExpense) {
        externalLoans.filter {
            it.destination == "DIRECT_TO_SUPPLIER" &&
                (it.linkedExpenseId == 0L || (initialExpense != null && it.linkedExpenseId == initialExpense.id))
        }
    }
    var selectedExternalLoanId by remember(initialExpense, availableDirectLoans) {
        mutableLongStateOf(initialExpense?.externalLoanId?.takeIf { it > 0L } ?: availableDirectLoans.firstOrNull()?.id ?: 0L)
    }
    var isLoanDropdownOpen by remember { mutableStateOf(false) }
    var paymentMode by remember { mutableStateOf("Cash") }
    var isTypeDropdownOpen by remember { mutableStateOf(false) }
    var showAddCategory by remember { mutableStateOf(false) }
    val categoryChoices = com.example.data.expense.ExpenseCategories.choices(customExpenseCategories, listOfNotNull(initialExpense?.expenseType))
    var isOperatorDropdownOpen by remember { mutableStateOf(false) }
    var isTractorDropdownOpen by remember { mutableStateOf(false) }
    var isPaymentModeDropdownOpen by remember { mutableStateOf(false) }
    var hasValidated by remember { mutableStateOf(false) }
    val originalAmount = initialExpense?.amount?.takeIf { isEditMode }
    val allowRefund = originalAmount != null && originalAmount < 0.0
    val selectedLoan = availableDirectLoans.firstOrNull { it.id == selectedExternalLoanId }
    val parsedAmt = com.example.data.expense.ExpenseAmountInput.parseForRecord(amountText, originalAmount)
    val isLoanFundingMode = selectedWhoPaid == "Loan Funded"
    val isLoanSelectionValid = !isLoanFundingMode || (FinancialFeatureAvailability.newLoanTransactionsEnabled && selectedLoan != null && parsedAmt != null && parsedAmt > 0.0 && parsedAmt <= selectedLoan.principalAmount + 0.001)
    val isAmountValid = parsedAmt != null && (!isLoanFundingMode || selectedLoan == null || parsedAmt <= selectedLoan.principalAmount + 0.001)
    val formDateFormat = remember(isTamil) { SimpleDateFormat("dd/MM/yyyy  hh:mm a", if (isTamil) Locale("ta", "IN") else Locale.ENGLISH) }
    fun doSave() {
        if (isSaving) return
        hasValidated = true
        val amt = com.example.data.expense.ExpenseAmountInput.parseForRecord(amountText, originalAmount)
        if (amt != null && isLoanSelectionValid) {
            val matchedTractor = tractors.find { it.label == selectedTractor }
            val currentActor = if (isOwner) {
                settings.ownerName.ifBlank { actorName.ifBlank { settings.activePartnerName.ifBlank { "Owner" } } }
            } else {
                actorName.ifBlank { settings.activePartnerName.ifBlank { "Partner" } }
            }
            val cleanOperator = initialExpense?.operatorName
                ?: workspaceMembers.firstOrNull { it.workspaceId == settings.workspaceId && it.uid == (if (isOwner) selectedTargetUid else currentUid) }
                    ?.displayName.orEmpty().ifBlank { currentActor }
            val finalAddedByPartner = if (!isOwner) currentActor else (initialExpense?.addedByPartner?.ifBlank { null } ?: currentActor)
            val isBusinessPaid = selectedWhoPaid.equals("Business Paid", ignoreCase = true)
            val isLoanFunded = selectedWhoPaid.equals("Loan Funded", ignoreCase = true)
            val finalPaidByPartner = if (!isBusinessPaid && !isLoanFunded) {
                initialExpense?.paidByPartner?.takeIf { it.isNotBlank() }
                    ?: workspaceMembers.firstOrNull { it.uid == (initialExpense?.expenseForUid ?: selectedTargetUid) }
                        ?.displayName.orEmpty().ifBlank { cleanOperator.ifBlank { currentActor } }
            } else ""
            val finalPaidByUid = if (!isBusinessPaid && !isLoanFunded) {
                initialExpense?.paidByUid?.takeIf { it.isNotBlank() }
                    ?: initialExpense?.expenseForUid?.takeIf { it.isNotBlank() }
                    ?: if (!isOwner) currentUid else selectedTargetUid
            } else ""
            val targetMemberUid = if (isOwner) selectedTargetUid else currentUid

            val expense = ExpenseEntity(
                id = initialExpense?.id ?: 0,
                workspaceId = initialExpense?.workspaceId ?: "",
                expenseType = selectedType,
                amount = amt,
                tractorId = matchedTractor?.id ?: 0,
                tractorLabel = selectedTractor,
                operatorName = cleanOperator,
                description = descriptionText,
                relatedJobId = initialExpense?.relatedJobId,
                addedByPartner = finalAddedByPartner,
                dateTimestamp = selectedTimestamp,
                createdAt = initialExpense?.createdAt ?: System.currentTimeMillis(),
                paidBy = when {
                    isLoanFunded -> "Loan Funded"
                    isBusinessPaid -> "Business Paid"
                    else -> "I Paid"
                },
                paidByPartner = finalPaidByPartner,
                paidByUid = finalPaidByUid,
                expenseForUid = initialExpense?.expenseForUid?.takeIf { it.isNotBlank() } ?: targetMemberUid,
                financialAttributionUid = initialExpense?.financialAttributionUid?.takeIf { it.isNotBlank() } ?: targetMemberUid,
                createdByUid = initialExpense?.createdByUid ?: currentUid,
                createdByRole = initialExpense?.createdByRole ?: (if (isOwner) "owner" else "partner"),
                fundingSource = if (isLoanFunded) "EXTERNAL_LOAN" else "",
                externalLoanId = if (isLoanFunded) (selectedLoan?.id ?: 0L) else 0L,
                loanFundingMode = if (isLoanFunded) "DIRECT_TO_SUPPLIER" else ""
            )
            onSaveExpense(expense)
        }
    }
    if (showAddCategory && onAddExpenseCategory != null) com.example.ui.components.AddExpenseCategoryDialog(
        isTamil = isTamil, onDismiss = { showAddCategory = false }, onSave = onAddExpenseCategory,
        onSelected = { selectedType = it }
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF9FAFB))
    ) {
        // Top Navigation Bar
        Surface(
            color = Color(0xFF072D18), // Consistent Dark Green Header
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, enabled = !isSaving) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isTamil) "பின்விளக்கம்" else "Back",
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isEditMode) (if (isTamil) "செலவைத் திருத்து" else "Edit Expense") else (if (isTamil) "செலவு சேர்க்க" else "Add Expense"),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                // Top Right Save Text + Icon Button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !isSaving) { doSave() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = if (isTamil) "சேமி" else "Save",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isTamil) "சேமி" else "Save",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
        // Form Body
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Row 1: Date & Time* (Left) and Expense Type* (Right)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Date & Time Field (Full visible datetime)
                    FormFieldCard(
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.CalendarToday,
                        label = if (isTamil) "தேதி & நேரம்*" else "Date & Time*",
                        value = if (selectedTimestamp > 0L) formDateFormat.format(Date(selectedTimestamp)) else reportDate(0L, isTamil),
                        isDropdown = false,
                        onClick = {
                            showDateTimePicker(context, selectedTimestamp) { pickedTime ->
                                selectedTimestamp = pickedTime
                            }
                        }
                    )
                    // Expense Type Field
                    Box(modifier = Modifier.weight(1f)) {
                        FormFieldCard(
                            icon = Icons.Default.Tag,
                            label = if (isTamil) "செலவு வகை*" else "Expense Type*",
                            value = getLocalizedExpenseType(selectedType, isTamil),
                            isDropdown = true,
                            onClick = { isTypeDropdownOpen = true }
                        )
                        DropdownMenu(
                            expanded = isTypeDropdownOpen,
                            onDismissRequest = { isTypeDropdownOpen = false }
                        ) {
                            categoryChoices.filter { onAddExpenseCategory == null || it != "Other" || initialExpense?.expenseType == "Other" }.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(getLocalizedExpenseType(type, isTamil)) },
                                    onClick = {
                                        selectedType = type
                                        isTypeDropdownOpen = false
                                    }
                                )
                            }
                            if (onAddExpenseCategory != null) DropdownMenuItem(
                                text = { Text(if (isTamil) "+ வகையைச் சேர்" else "+ Add Category") },
                                modifier = Modifier.testTag("expense-add-category"),
                                onClick = { isTypeDropdownOpen = false; showAddCategory = true }
                            )
                        }
                    }
                }
            }
            // Row 2: Operator* (Left) and Tractor (Chassis No.)* (Right)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Operator Dropdown (Default to logged in user)
                    Box(modifier = Modifier.weight(1f)) {
                        FormFieldCard(
                            icon = Icons.Default.Person,
                            label = if (isTamil) "இயக்குநர்*" else "Operator*",
                            value = selectedOperator,
                            isDropdown = initialExpense == null && isOwner && operatorOptions.size > 1,
                            onClick = { if (initialExpense == null && isOwner && operatorOptions.size > 1) isOperatorDropdownOpen = true }
                        )
                        if (initialExpense == null && isOwner && operatorOptions.size > 1) {
                            DropdownMenu(
                                expanded = isOperatorDropdownOpen,
                                onDismissRequest = { isOperatorDropdownOpen = false }
                            ) {
                                operatorOptions.forEach { operatorLabel ->
                                    DropdownMenuItem(
                                        text = { Text(operatorLabel) },
                                        onClick = {
                                            selectedOperator = operatorLabel
                                            selectedTargetUid = targetLabels[operatorLabel]?.uid.orEmpty()
                                            isOperatorDropdownOpen = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    // Tractor Dropdown
                    Box(modifier = Modifier.weight(1f)) {
                        FormFieldCard(
                            icon = Icons.Default.DirectionsCar,
                            label = if (isTamil) "டிராக்டர் (சேஸ் எண்)*" else "Tractor (Chassis No.)*",
                            value = selectedTractor,
                            isDropdown = true,
                            onClick = { isTractorDropdownOpen = true }
                        )
                        DropdownMenu(
                            expanded = isTractorDropdownOpen,
                            onDismissRequest = { isTractorDropdownOpen = false }
                        ) {
                            tractors.forEach { tractor ->
                                DropdownMenuItem(
                                    text = { Text(tractor.label) },
                                    onClick = {
                                        selectedTractor = tractor.label
                                        isTractorDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
            // Row 3: Amount (₹)* Input
            item {
                FormInputCard(
                    iconText = "₹",
                    label = if (isTamil) "தொகை (₹)*" else "Amount (₹)*",
                    value = amountText,
                    onValueChange = { amountText = it },
                    keyboardType = KeyboardType.Decimal,
                    placeholder = if (isTamil) "எ.கா: 2500" else "e.g. 2500",
                    isError = hasValidated && !isAmountValid,
                    errorMessage = if (allowRefund) {
                        if (isTamil) "ஏற்கனவே உள்ள திருப்பித் தரப்பட்ட தொகையை மாற்றாமல் வைத்திருக்கவும் அல்லது பூஜ்ஜியத்தை விட அதிகமான தொகையை உள்ளிடவும்" else "Keep the existing refund amount unchanged, or enter an amount greater than 0"
                    } else {
                        if (isTamil) "பூஜ்ஜியத்தை விட அதிகமான சரியான தொகையை உள்ளிடவும்" else "Enter a valid amount greater than 0"
                    },
                    testTag = "input_expense_amount"
                )
            }
            // Row 3.5: Who Paid? (I Paid / Business Paid)
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isTamil) "யார் செலுத்தியது?" else "Who paid?",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF64748B)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isIPaid = selectedWhoPaid == "I Paid"
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                width = if (isIPaid) 1.5.dp else 1.dp,
                                color = if (isIPaid) Color(0xFF0F9D58) else Color(0xFFCBD5E1)
                            ),
                            color = if (isIPaid) Color(0xFFF0FDF4) else Color.White,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .clickable { selectedWhoPaid = "I Paid" }
                                .testTag("who_paid_i_paid")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = if (isIPaid) Color(0xFF0F9D58) else Color(0xFF64748B),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isTamil) "நான்" else "I Paid",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    color = if (isIPaid) Color(0xFF0F9D58) else Color(0xFF334155)
                                )
                            }
                        }

                        val isBusinessPaid = selectedWhoPaid == "Business Paid"
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                width = if (isBusinessPaid) 1.5.dp else 1.dp,
                                color = if (isBusinessPaid) Color(0xFF0F9D58) else Color(0xFFCBD5E1)
                            ),
                            color = if (isBusinessPaid) Color(0xFFF0FDF4) else Color.White,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .clickable { selectedWhoPaid = "Business Paid" }
                                .testTag("who_paid_business")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Storefront,
                                    contentDescription = null,
                                    tint = if (isBusinessPaid) Color(0xFF0F9D58) else Color(0xFF64748B),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (isTamil) "வணிகம்" else "Business",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    color = if (isBusinessPaid) Color(0xFF0F9D58) else Color(0xFF334155)
                                )
                            }
                        }

                        if (FinancialFeatureAvailability.newLoanTransactionsEnabled) {
                            val isLoanOption = selectedWhoPaid == "Loan Funded"
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    width = if (isLoanOption) 1.5.dp else 1.dp,
                                    color = if (isLoanOption) Color(0xFF0F9D58) else Color(0xFFCBD5E1)
                                ),
                                color = if (isLoanOption) Color(0xFFF0FDF4) else Color.White,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .clickable { selectedWhoPaid = "Loan Funded" }
                                    .testTag("who_paid_loan_funded")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Payments,
                                        contentDescription = null,
                                        tint = if (isLoanOption) Color(0xFF0F9D58) else Color(0xFF64748B),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isTamil) "கடன் நிதி" else "Loan Funded",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        color = if (isLoanOption) Color(0xFF0F9D58) else Color(0xFF334155)
                                    )
                                }
                            }
                        }
                    }

                    if (isLoanFundingMode) {
                        if (availableDirectLoans.isEmpty()) {
                            Text(
                                text = if (isTamil) "விற்பனையாளருக்கு நேரடி கடன் எதுவும் இல்லை. முதலில் வெளிப்புற கடன்கள் பக்கத்தில் 'விற்பனையாளருக்கு நேரடி' கடனைச் சேர்க்கவும்."
                                else "No unlinked Direct-to-Supplier external loans available. Record one under External Loans first.",
                                fontSize = 11.5.sp,
                                color = Color(0xFFDC2626)
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                FormFieldCard(
                                    modifier = Modifier.fillMaxWidth().testTag("select_external_loan_card"),
                                    icon = Icons.Default.Payments,
                                    label = if (isTamil) "இணைக்கப்பட்ட கடன்*" else "Linked External Loan*",
                                    value = selectedLoan?.let { "${it.lenderName} (${formatInr(it.principalAmount, settings.currency)})" }
                                        ?: (if (isTamil) "கடனைத் தேர்ந்தெடுக்கவும்" else "Select Direct Loan"),
                                    isDropdown = true,
                                    onClick = { isLoanDropdownOpen = true }
                                )
                                DropdownMenu(
                                    expanded = isLoanDropdownOpen,
                                    onDismissRequest = { isLoanDropdownOpen = false }
                                ) {
                                    availableDirectLoans.forEach { loan ->
                                        DropdownMenuItem(
                                            text = { Text("${loan.lenderName} · ${formatInr(loan.principalAmount, settings.currency)}") },
                                            onClick = {
                                                selectedExternalLoanId = loan.id
                                                isLoanDropdownOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                            if (hasValidated && selectedLoan != null && parsedAmt != null && parsedAmt > selectedLoan.principalAmount + 0.001) {
                                Text(
                                    text = if (isTamil) "செலவுத் தொகை கடன் அசலை விட (${formatInr(selectedLoan.principalAmount, settings.currency)}) அதிகமாக இருக்கக்கூடாது"
                                    else "Amount cannot exceed loan principal (${formatInr(selectedLoan.principalAmount, settings.currency)})",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFFDC2626)
                                )
                            }
                        }
                    }
                }
            }
            // Row 4: Description / Purpose (Optional)
            item {
                FormInputCard(
                    icon = Icons.Default.Description,
                    label = if (isTamil) "விவரம் / நோக்கம் (விருப்பத்தேர்வு)" else "Description / Purpose (Optional)",
                    value = descriptionText,
                    onValueChange = { descriptionText = it },
                    keyboardType = KeyboardType.Text,
                    placeholder = if (isTamil) "எ.கா: களப் பணிக்கான டீசல் / டயர் பஞ்சர் பழுதுபார்த்தல்" else "e.g. Diesel for field work / Tyre puncture repair",
                    testTag = "input_expense_description"
                )
            }
            // Row 5: Payment Mode
            item {
                Box(modifier = Modifier.fillMaxWidth()) {
                    FormFieldCard(
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Default.Payments,
                        label = if (isTamil) "கட்டண முறை" else "Payment Mode",
                        value = getLocalizedPaymentMode(paymentMode, isTamil),
                        isDropdown = true,
                        onClick = { isPaymentModeDropdownOpen = true }
                    )
                    DropdownMenu(
                        expanded = isPaymentModeDropdownOpen,
                        onDismissRequest = { isPaymentModeDropdownOpen = false }
                    ) {
                        PaymentModes.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(getLocalizedPaymentMode(mode, isTamil)) },
                                onClick = {
                                    paymentMode = mode
                                    isPaymentModeDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }
            // Required fields note
            item {
                Text(
                    text = if (isTamil) "* கட்டாயப் புலங்கள்" else "* Required fields",
                    fontSize = 11.5.sp,
                    color = Color(0xFFDC2626),
                    fontWeight = FontWeight.Medium
                )
            }
            // Big Green Save Button
            if (saveFailed) item {
                Text(
                    if (isTamil) "செலவைச் சாதனத்தில் சேமிக்க முடியவில்லை. விவரங்கள் இங்கே உள்ளன; மீண்டும் முயற்சிக்கவும்."
                    else "Could not save this expense on this device. Your details are still here; please try again.",
                    color = Color(0xFFDC2626), modifier = Modifier.testTag("expense_save_failed")
                )
            }
            item {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { doSave() },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF072D18)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("btn_save_expense_submit")
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isEditMode) (if (isTamil) "செலவைப் புதுப்பி" else "Update Expense") else (if (isTamil) "செலவைச் சேமி" else "Save Expense"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}
/* =========================================================================================
   3. EXPENSE DETAILS SCREEN
   ========================================================================================= */
@Composable
fun ExpenseDetailsScreen(
    expense: ExpenseEntity,
    jobs: List<JobEntryEntity> = emptyList(),
    settings: AppSettingsEntity,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    canEdit: Boolean = true,
    canDelete: Boolean = true,
    paymentMethod: String? = null
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val isTamil = settings.language.equals("TA", ignoreCase = true)
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    val visualConfig = getExpenseVisualConfig(expense.expenseType)

    val linkedJob = jobs.find { it.workspaceId == expense.workspaceId && it.id == expense.relatedJobId }
    val linkedCustomerName = linkedJob?.customerName?.ifBlank { null }
        ?: if (expense.description.startsWith("Expense for ") && expense.description.contains("'s job")) {
            expense.description.removePrefix("Expense for ").substringBefore("'s job")
        } else null
    val isLoanFunded = expense.fundingSource.equals("EXTERNAL_LOAN", ignoreCase = true) ||
        expense.paidBy.trim().equals("Loan Funded", ignoreCase = true)
    val isBusinessPaid = expense.paidBy.trim().equals("Business Paid", ignoreCase = true)
    val paidByValue = when {
        isLoanFunded ->
            if (isTamil) "கடன் நிதி · நேரடி விநியோகஸ்தர் (#${expense.externalLoanId})" else "Loan Funded · Direct to Supplier (#${expense.externalLoanId})"
        isBusinessPaid ->
            if (isTamil) "வணிகம் செலுத்தியது · பகிரப்பட்ட செலவு" else "Business Paid · Shared expense"
        else -> expense.paidByPartner.ifBlank { if (isTamil) "நான் செலுத்தினேன்" else "I Paid" }
    }
    val paidByIcon = when {
        isLoanFunded -> Icons.Default.Payments
        isBusinessPaid -> Icons.Default.Groups
        else -> Icons.Default.Person
    }
    val validPaymentMethod = paymentMethod?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F8F6))
    ) {
        // Consolidated Single Dark Forest-Green Header
        Surface(
            color = Color(0xFF072D18),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("expense_details_header")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("btn_back_expense_details")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isTamil) "பின்விளக்கம்" else "Back",
                            tint = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isTamil) "செலவு விவரங்கள்" else "Expense Details",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val shareText = buildExpenseWhatsAppMessage(expense, settings.businessName, isTamil)
                            sendWhatsAppMessage(context, null, shareText)
                        },
                        modifier = Modifier.testTag("btn_share_expense_top")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = if (isTamil) "பகிர்" else "Share",
                            tint = Color.White
                        )
                    }
                    if (canEdit) {
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.testTag("btn_edit_expense_top")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = if (isTamil) "செலவைத் திருத்து" else "Edit Expense",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }

        // Scrollable Details Body
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Top Summary Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF4FBF6)),
                border = BorderStroke(1.dp, Color(0xFFD1FAE5)),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("expense_summary_card")
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    ExpenseSummaryBottomWaveAccent(
                        modifier = Modifier.matchParentSize()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFDCFCE7)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = visualConfig.icon,
                                contentDescription = getLocalizedExpenseType(expense.expenseType, isTamil),
                                tint = Color(0xFF16A34A),
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = getLocalizedExpenseType(expense.expenseType, isTamil),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F172A)
                            )
                            Text(
                                text = if (expense.description.isNotBlank()) expense.description
                                else (if (isTamil) "விவரங்கள் எதுவும் வழங்கப்படவில்லை" else "No description provided"),
                                fontSize = 13.sp,
                                color = Color(0xFF475569),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (expense.tractorLabel.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Agriculture,
                                        contentDescription = null,
                                        tint = Color(0xFF64748B),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${if (isTamil) "டிராக்டர்" else "Tractor"}: ${expense.tractorLabel}",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFF475569),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ExpenseAmountPill(
                                amountText = formatInr(expense.amount, settings.currency),
                                fontSizeSp = 17f
                            )
                            if (validPaymentMethod != null) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xFFDCFCE7),
                                    modifier = Modifier.testTag("expense_payment_method_badge")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Payments,
                                            contentDescription = null,
                                            tint = Color(0xFF15803D),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = getLocalizedPaymentMode(validPaymentMethod, isTamil),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF15803D),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Compact Expense Reference Card (Visual Shortening + Full-ID Clipboard Copy)
            val copiedToastText = if (isTamil) "செலவு எண் நகலெடுக்கப்பட்டது" else "Expense ID copied"
            ExpenseReferenceCard(
                expenseId = expense.id,
                isTamil = isTamil,
                onCopy = {
                    clipboardManager.setText(AnnotatedString(expense.id.toString()))
                    Toast.makeText(context, copiedToastText, Toast.LENGTH_SHORT).show()
                }
            )

            // 3. Structured Expense Details Information Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("expense_details_info_card")
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    val fontScale = LocalDensity.current.fontScale
                    val stackPairs = maxWidth < 290.dp || fontScale >= 1.2f

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Pair 1: Date & Time | Operator
                        ExpenseResponsiveFieldPair(
                            stackVertically = stackPairs,
                            leftIcon = Icons.Default.CalendarToday,
                            leftLabel = if (isTamil) "தேதி & நேரம்" else "Date & Time",
                            leftValue = reportDate(expense.dateTimestamp, isTamil, "dd MMM yyyy, hh:mm a"),
                            rightIcon = Icons.Default.Person,
                            rightLabel = if (isTamil) "இயக்குநர்" else "Operator",
                            rightValue = expense.operatorName.ifBlank { if (isTamil) "பதிவு செய்யப்படவில்லை" else "Not recorded" }
                        )
                        HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)

                        // Pair 2: Tractor (Chassis No.) | Expense Type
                        ExpenseResponsiveFieldPair(
                            stackVertically = stackPairs,
                            leftIcon = Icons.Default.Agriculture,
                            leftLabel = if (isTamil) "டிராக்டர் (சேஸ் எண்)" else "Tractor (Chassis No.)",
                            leftValue = expense.tractorLabel.ifBlank { if (isTamil) "பதிவு செய்யப்படவில்லை" else "Not recorded" },
                            rightIcon = Icons.Default.Tag,
                            rightLabel = if (isTamil) "செலவு வகை" else "Expense Type",
                            rightValue = getLocalizedExpenseType(expense.expenseType, isTamil)
                        )

                        // Conditional Full-Width Row: Related Customer / Job
                        if (linkedCustomerName != null) {
                            HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)
                            ExpenseDetailFieldRow(
                                icon = Icons.Default.Person,
                                label = if (isTamil) "தொடர்புடைய வாடிக்கையாளர் / வேலை" else "Related Customer / Job",
                                value = linkedCustomerName,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)

                        // Full-Width Row: Paid By
                        ExpenseDetailFieldRow(
                            icon = paidByIcon,
                            label = if (isTamil) "செலுத்தியவர்" else "Paid By",
                            value = paidByValue,
                            modifier = Modifier.fillMaxWidth()
                        )

                        HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)

                        // Pair 3: Added By | Created At
                        ExpenseResponsiveFieldPair(
                            stackVertically = stackPairs,
                            leftIcon = Icons.Default.Person,
                            leftLabel = if (isTamil) "சேர்த்தவர்" else "Added By",
                            leftValue = com.example.data.auth.RecordIdentityPolicy.savedCreatorLabel(
                                expense.addedByPartner,
                                expense.createdByUid,
                                isTamil
                            ),
                            rightIcon = Icons.Default.Schedule,
                            rightLabel = if (isTamil) "உருவாக்கப்பட்ட நேரம்" else "Created At",
                            rightValue = reportDate(expense.createdAt, isTamil, "dd MMM yyyy, hh:mm a")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 4. Delete Expense Button
            if (canDelete) {
                OutlinedButton(
                    onClick = { showDeleteConfirmDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFFFEF2F2)),
                    border = BorderStroke(1.dp, Color(0xFFFCA5A5)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("btn_delete_expense_details")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = Color(0xFFDC2626),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isTamil) "செலவை நீக்கு" else "Delete Expense",
                        color = Color(0xFFDC2626),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
    // Confirmation Alert
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text(if (isTamil) "செலவை நீக்கவா?" else "Delete Expense?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (isTamil) "ரூ. ${formatInr(expense.amount, settings.currency)} மதிப்புள்ள இந்த ${getLocalizedExpenseType(expense.expenseType, isTamil)} செலவுப் பதிவை நிச்சயமாக நீக்க விரும்புகிறீர்களா? இந்தச் செயலைத் திரும்பப் பெற முடியாது."
                    else "Are you sure you want to delete this ${expense.expenseType} record of ${formatInr(expense.amount, settings.currency)}? This action cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmDialog = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text(if (isTamil) "நீக்கு" else "Delete", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text(if (isTamil) "ரத்து" else "Cancel")
                }
            }
        )
    }
}

@Composable
private fun ExpenseResponsiveFieldPair(
    stackVertically: Boolean,
    leftIcon: ImageVector,
    leftLabel: String,
    leftValue: String,
    rightIcon: ImageVector,
    rightLabel: String,
    rightValue: String
) {
    if (stackVertically) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ExpenseDetailFieldRow(
                icon = leftIcon,
                label = leftLabel,
                value = leftValue,
                modifier = Modifier.fillMaxWidth()
            )
            HorizontalDivider(color = Color(0xFFF1F5F9), thickness = 1.dp)
            ExpenseDetailFieldRow(
                icon = rightIcon,
                label = rightLabel,
                value = rightValue,
                modifier = Modifier.fillMaxWidth()
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExpenseDetailFieldRow(
                icon = leftIcon,
                label = leftLabel,
                value = leftValue,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(Color(0xFFF1F5F9))
            )
            ExpenseDetailFieldRow(
                icon = rightIcon,
                label = rightLabel,
                value = rightValue,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
/* =========================================================================================
   Helper Form Components
   ========================================================================================= */
@Composable
fun FormFieldCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    isDropdown: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.White,
        border = CardDefaults.outlinedCardBorder().copy(brush = SolidColor(Color(0xFFE5E7EB))),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0xFF16A34A),
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 10.sp,
                    color = Color(0xFF6B7280),
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = value,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF111827),
                    maxLines = 2,
                    lineHeight = 15.sp,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isDropdown) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Color(0xFF9CA3AF),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
@Composable
fun FormInputCard(
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconText: String? = null,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    isError: Boolean = false,
    errorMessage: String = "",
    testTag: String = ""
) {
    val coroutineScope = rememberCoroutineScope()
    val requester = remember { BringIntoViewRequester() }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.White,
        border = CardDefaults.outlinedCardBorder().copy(
            brush = SolidColor(if (isError) Color(0xFFDC2626) else Color(0xFFE5E7EB))
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color(0xFF16A34A),
                        modifier = Modifier.size(18.dp)
                    )
                } else if (iconText != null) {
                    Text(
                        text = iconText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF16A34A)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        color = Color(0xFF6B7280),
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedTextField(
                        value = value,
                        onValueChange = onValueChange,
                        placeholder = { Text(placeholder, fontSize = 13.sp, color = Color(0xFF9CA3AF)) },
                        singleLine = keyboardType == KeyboardType.Number,
                        maxLines = if (keyboardType == KeyboardType.Number) 1 else 3,
                        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .trackFocusedField(requester, coroutineScope)
                            .testTag(testTag)
                    )
                }
            }
            if (isError && errorMessage.isNotBlank()) {
                Text(
                    text = errorMessage,
                    color = Color(0xFFDC2626),
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}
@Composable
fun DetailInfoItem(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF16A34A),
            modifier = Modifier.size(18.dp)
        )
        Column {
            Text(
                text = label,
                fontSize = 10.sp,
                color = Color(0xFF6B7280),
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF111827),
                maxLines = 2,
                lineHeight = 15.sp,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
/* =========================================================================================
   Date & Time Helper Utilities
   ========================================================================================= */
fun showDatePicker(context: Context, initialMillis: Long, onPicked: (Long) -> Unit) {
    val cal = com.example.data.expense.ExpenseDateRange.calendar(initialMillis)
    DatePickerDialog(
        context,
        { _, year, month, dayOfMonth ->
            val resultCal = com.example.data.expense.ExpenseDateRange.calendar(initialMillis).apply {
                timeInMillis = initialMillis
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month)
                set(Calendar.DAY_OF_MONTH, dayOfMonth)
            }
            onPicked(com.example.data.expense.ExpenseDateRange.startOfDay(resultCal.timeInMillis))
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}
fun showDateTimePicker(context: Context, initialMillis: Long, onPicked: (Long) -> Unit) {
    val cal = Calendar.getInstance().apply { timeInMillis = initialMillis }
    DatePickerDialog(
        context,
        { _, year, month, dayOfMonth ->
            TimePickerDialog(
                context,
                { _, hourOfDay, minute ->
                    val resultCal = Calendar.getInstance().apply {
                        set(Calendar.YEAR, year)
                        set(Calendar.MONTH, month)
                        set(Calendar.DAY_OF_MONTH, dayOfMonth)
                        set(Calendar.HOUR_OF_DAY, hourOfDay)
                        set(Calendar.MINUTE, minute)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    onPicked(resultCal.timeInMillis)
                },
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                false
            ).show()
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}
fun getStartOfDayMillis(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
fun getEndOfDayMillis(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
    }.timeInMillis
}
fun getStartOfWeekMillis(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
fun getStartOfMonthMillis(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
