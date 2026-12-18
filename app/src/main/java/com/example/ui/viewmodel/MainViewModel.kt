package com.example.ui.viewmodel

import com.example.ui.util.FinancialFeatureAvailability

import com.example.data.firebase.asCustomerChoice

import com.example.data.repository.awaitWorkspaceRequest
import com.example.data.repository.onWorkspaceFailure
import android.app.Activity
import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.database.AppDatabase
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.TractorEntity
import com.example.data.entity.WithdrawalEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.ChecklistItemEntity
import com.example.data.entity.WorkTypeExtensionEntity
import com.example.data.entity.ExternalLoanEntity
import com.example.data.entity.ExternalLoanRepaymentEntity
import com.example.data.entity.BorrowingRequestEntity
import com.example.data.entity.SettlementObligationEntity
import com.example.data.entity.SettlementRepaymentEntity
import com.example.data.entity.AppNotificationEntity
import com.example.data.firebase.AuthState
import com.example.data.firebase.UserProfile
import com.example.data.firebase.AccountLookupResult
import com.example.data.firebase.Workspace
import com.example.data.firebase.WorkspaceInvitation
import com.example.data.firebase.WorkspaceMember
import com.example.data.firebase.normalizePhoneNumber
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import com.example.data.network.NetworkMonitor
import com.example.data.repository.AuthRepository
import com.example.data.repository.SettingsSyncState
import com.example.data.repository.WorkspaceInitState
import com.example.data.repository.WorkspaceRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class BottomTab {
    HOME,
    REPORT,
    NEW_ENTRY,
    ACCOUNT
}

enum class ReportSubPage {
    MENU,
    EXPENSES,
    BALANCE_SHEET,
    BUSINESS_OVERVIEW,
    WITHDRAWAL,
    CUSTOMER_CREDIT_DUE,
    COLLECTION_HISTORY,
    MONTHLY_BUSINESS_STATEMENT,
    OLD_ENTRY,
    EXTERNAL_LOANS,
    SETTLEMENTS
}

enum class AccountSubPage {
    MAIN,
    MY_ACCOUNT,
    MANAGE_TRACTORS,
    MANAGE_PARTNERS,
    SETTINGS,
    EDIT_PROFILE,
    SQLITE_SYNC_STATUS,
    DELETED_USERS,
    PRINTER_SETTINGS
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getInstance(application)
    private val authRepository = AuthRepository.getInstance(application)
    private val workspaceRepository = WorkspaceRepository.getInstance(application, database)
    private val networkMonitor = NetworkMonitor(application)
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
    val printerManager: com.example.printing.BluetoothPrinterManager =
        com.example.printing.BluetoothPrinterManager(application)
    val printJobCoordinator: com.example.printing.PrintJobCoordinator =
        com.example.printing.PrintJobCoordinator(application, printerManager)

    // Workspace & Authentication State
    val currentWorkspace: StateFlow<Workspace?> = workspaceRepository.currentWorkspace
    val isWorkspaceInitialized: StateFlow<Boolean> = workspaceRepository.isInitialized
    val settingsSyncState: StateFlow<SettingsSyncState> = workspaceRepository.settingsSyncState
    val authState: StateFlow<AuthState> = authRepository.authState
    val currentUserProfile: StateFlow<UserProfile?> = authRepository.currentUserProfile
    val currentUid: String?
        get() = authRepository.currentUid

    private val _isStartupAuthResolved = MutableStateFlow(false)
    val isStartupAuthResolved: StateFlow<Boolean> = _isStartupAuthResolved.asStateFlow()

    // Phone verification ID tracker for OTP flow
    private val _phoneVerificationId = MutableStateFlow<String?>(null)
    val phoneVerificationId: StateFlow<String?> = _phoneVerificationId.asStateFlow()

    val cloudConnectionState by lazy {
        combine(workspaceRepository.cloudConnectionState, localSyncStatus, cashBalanceAdjustments) { cloud, local, cash ->
            com.example.data.firebase.CashBalanceAdjustmentPolicy.connection(cloud, local.loaded, cash)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.firebase.CloudConnectionState.CONNECTING)
    }
    fun retryCloudListeners() = workspaceRepository.retryCloudListeners()

    val cashBalanceAdjustments get() = workspaceRepository.cashBalanceAdjustments

    fun saveCashBalanceAdjustment(amount: Long, calculated: Long, revision: Long, reason: String, operationId: String, onResult: (String?) -> Unit) {
        val ws = activeWorkspaceId.value.orEmpty()
        val actor = currentUid.orEmpty()
        viewModelScope.launch {
            val result = runCatching {
                require(isOnline.value) { "Connect to the internet before adjusting shared cash" }
                require(workspaceRepository.verifiedWorkspaceContext.value == (actor to ws)) { "Verify workspace access first" }
                require(cloudConnectionState.value == com.example.data.firebase.CloudConnectionState.CONNECTED) { "Wait for cloud records to finish synchronizing" }
                workspaceRepository.saveCashBalanceAdjustment(ws, actor, amount, calculated, revision, reason, operationId)
            }
            onResult(result.exceptionOrNull()?.message)
        }
    }

    // Sync State
    private val _isSyncing = MutableStateFlow(false)
    private val backgroundSync = runCatching {
        androidx.work.WorkManager.getInstance(application).getWorkInfosByTagFlow("trac-ledger-sync")
    }.getOrElse { flowOf(emptyList<androidx.work.WorkInfo>()) }
    val isSyncing: StateFlow<Boolean> = combine(_isSyncing, backgroundSync) { foreground, work ->
        foreground || work.any { it.state == androidx.work.WorkInfo.State.RUNNING }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _syncMessage = MutableStateFlow("")
    val syncMessage: StateFlow<String> = _syncMessage.asStateFlow()
    val pendingActions by lazy {
        combine(authorizedWorkspaceId, currentUserProfile, workspaceRepository.verifiedWorkspaceContext) { ws, profile, verified ->
            if (!ws.isNullOrBlank() && profile?.uid == currentUid && verified == (profile?.uid to ws)) ws else null
        }.flatMapLatest { ws ->
            if (ws.isNullOrBlank()) flowOf(emptyList<com.example.data.entity.PendingOperationEntity>())
            else workspaceRepository.pendingOperations(ws)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    }


    // Force Simulated Offline Toggle for user demonstration/testing
    private val _simulatedOffline = MutableStateFlow(false)
    val simulatedOffline: StateFlow<Boolean> = _simulatedOffline.asStateFlow()

    // Effective online state (considers real network + simulation toggle)
    val isEffectiveOnline: StateFlow<Boolean> = combine(isOnline, _simulatedOffline) { online, simOff ->
        online && !simOff
    }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    // App Navigation & Tab State
    private val _currentTab = MutableStateFlow(BottomTab.HOME)
    val currentTab: StateFlow<BottomTab> = _currentTab.asStateFlow()

    private val _currentReportSubPage = MutableStateFlow(ReportSubPage.MENU)
    val currentReportSubPage: StateFlow<ReportSubPage> = _currentReportSubPage.asStateFlow()

    private val _currentAccountSubPage = MutableStateFlow(AccountSubPage.MAIN)
    val currentAccountSubPage: StateFlow<AccountSubPage> = _currentAccountSubPage.asStateFlow()

    // Persistent in-memory draft state for New Work Entry
    private val _newEntryDraft = MutableStateFlow<NewEntryDraft?>(null)
    val newEntryDraft: StateFlow<NewEntryDraft?> = _newEntryDraft.asStateFlow()

    private val _isSavingJob = MutableStateFlow(false)
    val isSavingJob: StateFlow<Boolean> = _isSavingJob.asStateFlow()

    val workspaceInitState: StateFlow<WorkspaceInitState> = workspaceRepository.workspaceInitState
    val activeWorkspaceId: StateFlow<String?> = workspaceRepository.activeWorkspaceId
    val personalWorkspaceId: StateFlow<String?> = workspaceRepository.personalWorkspaceId
    val visibleWorkspaceIds: StateFlow<Set<String>> = workspaceRepository.visibleWorkspaceIds
    val pendingInvitations: StateFlow<List<WorkspaceInvitation>> = workspaceRepository.pendingInvitations
    val workspaceMembers: StateFlow<List<WorkspaceMember>> = workspaceRepository.workspaceMembers
    val activeWorkspaceMembers: StateFlow<List<WorkspaceMember>> = workspaceRepository.activeWorkspaceMembers
    val isCollaborationOwner: StateFlow<Boolean> = workspaceRepository.isCollaborationOwner
    val lockedPages: StateFlow<Set<String>> = workspaceRepository.lockedPagesState
    val accessControlState: StateFlow<com.example.data.auth.AccessControlDocument> = workspaceRepository.accessControlState

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentUserRole: StateFlow<String> = kotlinx.coroutines.flow.combine(
        activeWorkspaceId,
        workspaceRepository.activeWorkspaceMembers,
        authState,
        workspaceRepository.verifiedWorkspaceContext
    ) { wsId, members, state, verifiedContext ->
        // AUTHORITATIVE ROLE SOURCE: workspaces/{workspaceId}/members/{uid}.role
        // The role is NEVER inferred from workspace ownership, so an Owner and a Partner who
        // share the same workspaceId are still distinguished correctly.
        val uid = currentUid ?: ""
        if (uid.isBlank() || state !is AuthState.Authenticated || state.profile.uid != uid || verifiedContext != (uid to wsId)) return@combine ""
        val member = members.firstOrNull { it.uid == uid && it.workspaceId == wsId && it.status.equals("active", true) && it.role.isNotBlank() }
        val rawRole = member?.role
        com.example.data.auth.RoleUtils.normalizeRole(rawRole)
        // Unverified membership grants no role.
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val authorizedWorkspaceId = combine(activeWorkspaceId, currentUserRole) { ws, role ->
        ws.takeIf { role.isNotBlank() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val deletedUsers = combine(authorizedWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (wsId, role) ->
        if (wsId.isNullOrBlank() || role != com.example.data.auth.RoleUtils.ROLE_OWNER) flowOf(emptyList<com.example.data.entity.DeletedMemberEntity>()) else workspaceRepository.deletedMembers(wsId)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _deletedUsersError = MutableStateFlow("")
    val deletedUsersError: StateFlow<String> = _deletedUsersError
    fun refreshDeletedUsers() { viewModelScope.launch {
        try { workspaceRepository.refreshDeletedMembers(); _deletedUsersError.value = "" }
        catch (e: Exception) { _deletedUsersError.value = e.message ?: "Unable to refresh removed members" }
    } }
    fun permanentlyDeleteUser(uid: String, confirmation: String) { viewModelScope.launch {
        try { workspaceRepository.permanentlyDeleteMember(uid, confirmation); _deletedUsersError.value = "" }
        catch (e: Exception) { _deletedUsersError.value = e.message ?: "Purge pending; retry when connected" }
    } }

    val isOperator: StateFlow<Boolean> = currentUserRole.map { it == com.example.data.auth.RoleUtils.ROLE_OPERATOR }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)


    @OptIn(ExperimentalCoroutinesApi::class)
    val workTypeExtensions: StateFlow<List<WorkTypeExtensionEntity>> = combine(
        activeWorkspaceId,
        personalWorkspaceId,
        visibleWorkspaceIds
    ) { active, personal, visible ->
        val targetWorkspaces = mutableSetOf<String>()
        if (!active.isNullOrBlank()) targetWorkspaces.add(active)
        if (!personal.isNullOrBlank()) targetWorkspaces.add(personal)
        targetWorkspaces.addAll(visible.filter { it.isNotBlank() })
        targetWorkspaces.toList()
    }.flatMapLatest { targetWorkspaces ->
        if (targetWorkspaces.isEmpty()) MutableStateFlow(emptyList())
        else database.workTypeExtensionDao().getExtensionsForWorkspaces(targetWorkspaces)
    }.map { list ->
        list.distinctBy { it.name.trim().lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun isAccountBlocked(): Boolean = com.example.data.auth.AuthorizationManager.isAccountBlocked()
    val syncCapabilities = workspaceRepository.syncCapabilities

    @OptIn(ExperimentalCoroutinesApi::class)
    val expenseCategories: StateFlow<List<com.example.data.entity.ExpenseCategoryEntity>> = activeWorkspaceId.flatMapLatest { ws ->
        if (ws.isNullOrBlank()) kotlinx.coroutines.flow.flowOf(emptyList())
        else workspaceRepository.getExpenseCategoriesFlow(ws)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addExpenseCategory(name: String, onSuccess: (String) -> Unit, onError: (String) -> Unit) {
        val ws = activeWorkspaceId.value.orEmpty()
        val actor = currentUid.orEmpty()
        viewModelScope.launch {
            try {
                val selected = workspaceRepository.addExpenseCategory(name, ws, actor)
                if (activeWorkspaceId.value == ws && currentUid.orEmpty() == actor) onSuccess(selected)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) { onError(e.message ?: "Unable to add category") }
        }
    }

    fun canCreateNewEntry(): Boolean = currentUserRole.value in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER, com.example.data.auth.RoleUtils.ROLE_OPERATOR)

    fun canCreateOldEntry(): Boolean = com.example.data.auth.AuthorizationManager.canCreateOldEntry(isCollaborationOwner.value, currentUserRole.value)

    fun canEditEntry(job: com.example.data.entity.JobEntryEntity): Boolean {
        if (job.workspaceId != activeWorkspaceId.value || activeWorkspaceMembers.value.any {
            it.uid in setOf(job.createdByUid, job.entryForUid, job.financialAttributionUid) && it.status.equals("removed", true)
        }) return false
        val currentActorName = settings.value.activePartnerName.ifBlank { null } ?: settings.value.ownerName.ifBlank { null } ?: "Partner"
        return com.example.data.auth.AuthorizationManager.canEditEntry(
            job = job,
            isOwner = isCollaborationOwner.value,
            currentActorName = currentActorName,
            currentUid = currentUid ?: "",
            role = currentUserRole.value
        )
    }

    fun canDeleteEntry(job: com.example.data.entity.JobEntryEntity): Boolean {
        if (job.workspaceId != activeWorkspaceId.value || activeWorkspaceMembers.value.any {
            it.uid in setOf(job.createdByUid, job.entryForUid, job.financialAttributionUid) && it.status.equals("removed", true)
        }) return false
        val currentActorName = settings.value.activePartnerName.ifBlank { null } ?: settings.value.ownerName.ifBlank { null } ?: "Partner"
        return com.example.data.auth.AuthorizationManager.canDeleteEntry(
            job = job,
            isOwner = isCollaborationOwner.value,
            currentActorName = currentActorName,
            currentUid = currentUid ?: "",
            role = currentUserRole.value
        )
    }

    fun canDeleteCustomer(): Boolean = com.example.data.auth.AuthorizationManager.canDeleteCustomer(isCollaborationOwner.value, currentUserRole.value)

    fun canCollectPayment(): Boolean = com.example.data.auth.AuthorizationManager.canCollectPayment(isCollaborationOwner.value, currentUserRole.value)

    fun canDeleteCollection(): Boolean = canCollectPayment()

    fun deleteCollection(paymentId: Long, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!canDeleteCollection()) {
            onError("Collection reversal is unavailable for this role")
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.deletePayment(paymentId)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "deleteCollection failed: ${e.message}")
                onError(e.message ?: "Collection reversal failed")
            }
        }
    }

    fun canExportPdf(): Boolean = com.example.data.auth.AuthorizationManager.canCollectPayment(isCollaborationOwner.value, currentUserRole.value)

    fun canManageTractors(): Boolean = com.example.data.auth.AuthorizationManager.canManageTractors(isCollaborationOwner.value, currentUserRole.value)

    fun canManagePartners(): Boolean = com.example.data.auth.AuthorizationManager.canManagePartners(isCollaborationOwner.value)

    fun canAddExtension(): Boolean = com.example.data.auth.AuthorizationManager.canAddExtension(isCollaborationOwner.value, currentUserRole.value)

    fun canEditBusinessName(): Boolean = com.example.data.auth.AuthorizationManager.canEditBusinessName(isCollaborationOwner.value)

    fun addExtension(name: String, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!canAddExtension()) {
            onError("You do not have permission to add extensions")
            return
        }
        viewModelScope.launch {
            try {
                val wsId = activeWorkspaceId.value ?: personalWorkspaceId.value ?: ""
                workspaceRepository.addExtension(name, wsId)
                onSuccess()
            } catch (e: Exception) {
                onError(e.message ?: "Failed to add extension")
            }
        }
    }

    fun getPartnerLockedPages(partnerKey: String): Set<String> {
        val wsId = activeWorkspaceId.value ?: ""
        return workspaceRepository.getPartnerLockedPages(wsId, partnerKey)
    }

    fun setPartnerPageLocked(partnerKey: String, pageKey: String, isLocked: Boolean) {
        val wsId = activeWorkspaceId.value ?: ""
        workspaceRepository.setPartnerPageLocked(wsId, partnerKey, pageKey, isLocked)
    }

    fun setPageLocked(pageKey: String, isLocked: Boolean) {
        val wsId = activeWorkspaceId.value ?: ""
        workspaceRepository.setPageLocked(wsId, pageKey, isLocked)
    }

    fun canAccessPage(pageKey: String): Boolean {
        return com.example.data.auth.AuthorizationManager.canAccessPage(
            pageKey = pageKey,
            isOwner = isCollaborationOwner.value,
            lockedPages = lockedPages.value,
            role = currentUserRole.value
        )
    }

    val genuinePartnerWorkspaces: StateFlow<List<Workspace>> = workspaceRepository.genuinePartnerWorkspaces
    val availableWorkspaces: StateFlow<List<Workspace>> = workspaceRepository.genuinePartnerWorkspaces

    fun retryWorkspaceDiscovery() {
        val profile = currentUserProfile.value ?: return
        viewModelScope.launch {
            awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
            loadAvailableWorkspaces()
        }
    }

    fun loadAvailableWorkspaces() {
        val profile = currentUserProfile.value ?: return
        viewModelScope.launch {
            try {
                workspaceRepository.getAvailableWorkspaces(profile)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _syncMessage.value = e.message ?: "Could not load workspaces"
            }
        }
    }

    fun switchWorkspace(
        targetWorkspaceId: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val profile = currentUserProfile.value
        if (profile == null) {
            onError("User profile not loaded")
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            val result = if (workspaceInitState.value is WorkspaceInitState.SelectionRequired)
                awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile, selectedWorkspaceId = targetWorkspaceId) }
            else awaitWorkspaceRequest { workspaceRepository.switchActiveWorkspace(targetWorkspaceId, profile) }
            _isSyncing.value = false
            result.onSuccess {
                _newEntryDraft.value = null
                setReportSubPage(ReportSubPage.MENU)
                setAccountSubPage(AccountSubPage.MAIN)
                setBottomTab(BottomTab.HOME)
                loadAvailableWorkspaces()
                onSuccess()
            }.onWorkspaceFailure { e ->
                onError(e.message ?: "Failed to switch workspace")
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val actorOperations = combine(authorizedWorkspaceId, currentUserProfile) { ws, profile -> ws to profile?.uid }.flatMapLatest { (ws, uid) ->
        if (ws.isNullOrBlank() || uid.isNullOrBlank()) MutableStateFlow(emptyList<com.example.data.entity.PendingOperationEntity>())
        else database.pendingOperationDao().observeActor(ws, uid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val localUnsyncedRecords = authorizedWorkspaceId.flatMapLatest { ws ->
        if (ws.isNullOrBlank()) flowOf(com.example.ui.util.LocalUnsyncedRecords())
        else combine(database.jobEntryDao().observeUnsyncedIdsForWorkspace(ws),
            database.expenseDao().observeUnsyncedIdsForWorkspace(ws),
            database.withdrawalDao().observeUnsyncedIdsForWorkspace(ws),
            database.customerDao().observeUnsyncedIdsForWorkspace(ws),
            database.paymentDao().observeUnsyncedIdsForWorkspace(ws)) { jobs, expenses, withdrawals, customers, payments ->
            fun keys(type: String, ids: List<Long>) = ids.map { com.example.ui.util.SyncRecordKey(type, it) }
            com.example.ui.util.LocalUnsyncedRecords(ws, (keys("JOB", jobs) + keys("EXPENSE", expenses) +
                keys("WITHDRAWAL", withdrawals) + keys("CUSTOMER", customers) + keys("PAYMENT", payments)).toSet())
        }
    }
    private val localSyncStatus = combine(authorizedWorkspaceId, currentUserProfile) { ws, profile -> ws to profile?.uid }
        .flatMapLatest { (ws, uid) ->
            if (ws.isNullOrBlank() || uid.isNullOrBlank()) flowOf(com.example.ui.util.LocalRecordSyncStatus())
            else combine(localUnsyncedRecords, database.pendingOperationDao().observeActor(ws, uid)) { local, actions ->
                com.example.ui.util.LocalRecordSyncStatus.from(ws, local, actions)
            }.onStart { emit(com.example.ui.util.LocalRecordSyncStatus()) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, com.example.ui.util.LocalRecordSyncStatus())
    private fun unsyncedCount(type: String) = localSyncStatus.map { it.count(type) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val unsyncedJobsCount = unsyncedCount("JOB")
    val unsyncedExpensesCount = unsyncedCount("EXPENSE")
    val unsyncedWithdrawalsCount = unsyncedCount("WITHDRAWAL")
    val unsyncedCustomersCount = unsyncedCount("CUSTOMER")
    val unsyncedPaymentsCount = unsyncedCount("PAYMENT")
    val totalUnsyncedCount: StateFlow<Int> = localSyncStatus.map { it.pendingRecords.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val rejectedOperationCount = localSyncStatus.map { it.reviewCount }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val blockedOperationCount = actorOperations.map { rows -> rows.count {
        com.example.ui.util.RetainedActionDetails.blocked(it)
    } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val retainedOperationWarning = combine(actorOperations, currentUserRole, localSyncStatus) { rows, role, status ->
        listOf(com.example.ui.util.RetainedOperationWarning.from(rows, role),
            if (status.untrackedRecords.isNotEmpty()) "${status.untrackedRecords.size} local records need sync verification; their data has been retained." else "")
            .filter { it.isNotBlank() }.joinToString("\n")
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    // 1. Settings & Profile scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val settings: StateFlow<AppSettingsEntity> = authorizedWorkspaceId.flatMapLatest { wsId ->
        val target = wsId
        database.appSettingsDao().getSettingsForWorkspace(target.orEmpty())
    }.combine(MutableStateFlow(Unit)) { set, _ -> set ?: AppSettingsEntity(workspaceId = activeWorkspaceId.value ?: personalWorkspaceId.value ?: "") }
     .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettingsEntity())

    val partnerPercentages: StateFlow<Map<String, Int>> = workspaceRepository.partnerPercentages

    // UID-based profit share allocations (new authoritative system)
    val profitShareAllocations: StateFlow<Map<String, Int>> = workspaceRepository.profitShareAllocations
    val profitShareAllocationDetails: StateFlow<Map<String, com.example.data.firebase.ProfitShareAllocation>> = workspaceRepository.profitShareAllocationDetails

    // 2. Partners scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val partners: StateFlow<List<PartnerEntity>> = authorizedWorkspaceId.flatMapLatest { wsId ->
        val target = wsId
        if (target.isNullOrBlank()) MutableStateFlow(emptyList())
        else database.partnerDao().getPartnersForWorkspace(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val authenticatedUserName: StateFlow<String> = combine(
        currentUserProfile,
        workspaceMembers,
        settings,
        isCollaborationOwner,
        partners
    ) { profile, members, st, isOwner, pts ->
        val user = try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser } catch (_: Exception) { null }
        val uid = currentUid ?: profile?.uid ?: user?.uid ?: ""
        val phone = profile?.phoneNumber ?: user?.phoneNumber
        val member = members.firstOrNull {
            (uid.isNotBlank() && it.uid == uid) ||
            (!phone.isNullOrBlank() && it.phoneNumber == phone)
        }
        val matchedPartner = pts.firstOrNull { p ->
            (!phone.isNullOrBlank() && p.phone.isNotBlank() && p.phone == phone) ||
            (!member?.phoneNumber.isNullOrBlank() && p.phone.isNotBlank() && p.phone == member?.phoneNumber)
        }

        if (isOwner) {
            profile?.displayName?.takeIf { it.isNotBlank() }
                ?: member?.displayName?.takeIf { it.isNotBlank() }
                ?: st.ownerName.takeIf { it.isNotBlank() }
                ?: user?.displayName?.takeIf { it.isNotBlank() }
                ?: st.activePartnerName.takeIf { it.isNotBlank() }
                ?: "Owner"
        } else {
            profile?.displayName?.takeIf { it.isNotBlank() }
                ?: member?.displayName?.takeIf { it.isNotBlank() }
                ?: matchedPartner?.name?.takeIf { it.isNotBlank() }
                ?: st.activePartnerName.takeIf { it.isNotBlank() && !it.equals(st.ownerName, ignoreCase = true) }
                ?: user?.displayName?.takeIf { it.isNotBlank() }
                ?: "Partner"
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val authenticatedUserRole: StateFlow<String> = combine(
        currentUserRole,
        isCollaborationOwner,
        workspaceMembers
    ) { role, isOwner, members ->
        val user = try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser } catch (_: Exception) { null }
        val uid = currentUid ?: user?.uid ?: ""
        val phone = user?.phoneNumber
        val member = members.firstOrNull {
            (uid.isNotBlank() && it.uid == uid) ||
            (!phone.isNullOrBlank() && it.phoneNumber == phone)
        }
        when {
            isOwner -> com.example.data.auth.RoleUtils.ROLE_OWNER
            member?.role?.equals("operator", ignoreCase = true) == true || role.equals("operator", ignoreCase = true) -> com.example.data.auth.RoleUtils.ROLE_OPERATOR
            else -> com.example.data.auth.RoleUtils.ROLE_PARTNER
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.auth.RoleUtils.ROLE_PARTNER)


    // 3. Tractors scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val tractors: StateFlow<List<TractorEntity>> = authorizedWorkspaceId.flatMapLatest { wsId ->
        val target = wsId
        if (target.isNullOrBlank()) MutableStateFlow(emptyList())
        else database.tractorDao().getTractorsForWorkspace(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 4. Customers scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val customers: StateFlow<List<CustomerEntity>> = combine(activeWorkspaceId, currentUserRole, authState) { wsId, role, state -> Triple(wsId, role, state) }.flatMapLatest { (target, role, state) ->
        if (target.isNullOrBlank() || state !is AuthState.Authenticated) MutableStateFlow(emptyList())
        else if (role == com.example.data.auth.RoleUtils.ROLE_OPERATOR)
            workspaceRepository.getBasicCustomersFlow(target).map { profiles -> profiles.filter { it.name.isNotBlank() }.map { it.asCustomerChoice() } }
        else if (!(role in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER))) MutableStateFlow(emptyList())
        else database.customerDao().getCustomersForWorkspace(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 5. Jobs scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    private val storedJobs: StateFlow<List<JobEntryEntity>> = combine(activeWorkspaceId, currentUserRole, authState) { wsId, role, state -> Triple(wsId, role, state) }.flatMapLatest { (target, role, state) ->
        if (target.isNullOrBlank() || state !is AuthState.Authenticated || !(role in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER, com.example.data.auth.RoleUtils.ROLE_OPERATOR))) MutableStateFlow(emptyList())
        else database.jobEntryDao().getJobsForWorkspace(target).map { records -> if (role == com.example.data.auth.RoleUtils.ROLE_OPERATOR) records.filter { !it.isHistorical && it.entryForUid.isNotBlank() } else records }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val jobs: StateFlow<List<JobEntryEntity>> = combine(storedJobs, customers) { rows, profiles ->
        com.example.ui.util.CustomerIdentity.jobs(rows, profiles)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 6. Expenses scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val expenses: StateFlow<List<ExpenseEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) MutableStateFlow(emptyList())
        else database.expenseDao().getExpensesForWorkspace(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 7. Withdrawals scoped to active workspace
    @OptIn(ExperimentalCoroutinesApi::class)
    val withdrawals: StateFlow<List<WithdrawalEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) MutableStateFlow(emptyList())
        else database.withdrawalDao().getWithdrawalsForWorkspace(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Aggregates & Financial calculations scoped to active workspace (derived directly from jobs as single source of truth)
    private val ledgerSummary = jobs.map { rows ->
        com.example.ui.util.FinancialCalculationEngine.calculateSummary(
            rows, emptyList(), emptyList(), com.example.ui.util.FinancialScope())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.ui.util.FinancialSummary())

    val customersWithDue: StateFlow<List<CustomerEntity>> = combine(customers, jobs) { customerRows, jobRows ->
        com.example.ui.util.FinancialCalculationEngine.synchronizeCustomers(customerRows, jobRows).filter { it.balanceDue > 0 }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totalReceived: StateFlow<Double> = ledgerSummary.map { it.totalReceived }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)
    val totalRecorded: StateFlow<Double> = ledgerSummary.map { it.totalRecorded }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)
    val totalPending: StateFlow<Double> = ledgerSummary.map { it.totalDue }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val totalCustomerDue: StateFlow<Double> = totalPending

    @OptIn(ExperimentalCoroutinesApi::class)
    val totalExpenses: StateFlow<Double> = expenses.map { records -> com.example.ui.util.FinancialCalculationEngine.roundMoney(records.sumOf { it.amount }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val totalWithdrawn: StateFlow<Double> = withdrawals.map { records -> com.example.ui.util.FinancialCalculationEngine.roundMoney(records.sumOf { it.amount }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cashPayments: StateFlow<List<PaymentEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) MutableStateFlow(emptyList())
        else workspaceRepository.getPaymentsFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val externalLoans: StateFlow<List<ExternalLoanEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) flowOf(emptyList())
        else workspaceRepository.getExternalLoansFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val externalLoanRepayments: StateFlow<List<ExternalLoanRepaymentEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) flowOf(emptyList())
        else workspaceRepository.getExternalLoanRepaymentsFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val borrowingRequests: StateFlow<List<BorrowingRequestEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) flowOf(emptyList())
        else workspaceRepository.getBorrowingRequestsFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val settlementObligations: StateFlow<List<SettlementObligationEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) flowOf(emptyList())
        else workspaceRepository.getSettlementObligationsFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val settlementRepayments: StateFlow<List<SettlementRepaymentEntity>> = combine(activeWorkspaceId, currentUserRole) { wsId, role -> wsId to role }.flatMapLatest { (target, role) ->
        if (target.isNullOrBlank() || role !in setOf(com.example.data.auth.RoleUtils.ROLE_OWNER, com.example.data.auth.RoleUtils.ROLE_PARTNER)) flowOf(emptyList())
        else workspaceRepository.getSettlementRepaymentsFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isOriginalWorkspaceCreator: StateFlow<Boolean> = combine(
        authState,
        activeWorkspaceId,
        currentWorkspace,
        currentUserRole
    ) { auth, wsId, workspace, role ->
        val uid = (auth as? AuthState.Authenticated)?.profile?.uid.orEmpty()
        val cleanWs = wsId.orEmpty()
        com.example.data.firebase.OwnerActivityPolicy.isOriginalWorkspaceCreator(
            uid = uid,
            activeWorkspaceId = cleanWs,
            workspace = workspace,
            currentUserRole = role,
            verifiedOriginalOwnerFallback = uid.isNotBlank() &&
                cleanWs.isNotBlank() &&
                workspaceRepository.isCurrentOriginalOwner(com.example.data.sync.OwnerVisitKey(cleanWs, uid))
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    @OptIn(ExperimentalCoroutinesApi::class)
    val notifications: StateFlow<List<AppNotificationEntity>> = combine(
        activeWorkspaceId,
        isOriginalWorkspaceCreator,
        authState
    ) { wsId, isCreator, auth ->
        Triple(wsId, isCreator, auth)
    }.flatMapLatest { (target, isCreator, auth) ->
        val uid = (auth as? AuthState.Authenticated)?.profile?.uid.orEmpty()
        if (target.isNullOrBlank() || uid.isBlank() || !isCreator) {
            flowOf(emptyList())
        } else {
            workspaceRepository.getVisibleNotificationsFlow(target, uid, true)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())


    private val ownerVisitForeground = MutableStateFlow(false)
    private val ownerVisitPrefs = application.getSharedPreferences("owner_activity_visits", android.content.Context.MODE_PRIVATE)
    private val _ownerVisit = MutableStateFlow<com.example.data.sync.OwnerVisit?>(null)
    internal val ownerVisit = _ownerVisit.asStateFlow()

    internal fun setOwnerVisitForeground(foreground: Boolean) {
        ownerVisitForeground.value = foreground
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun observeOwnerVisits() {
        val key = combine(activeWorkspaceId, currentUserRole, authState, currentWorkspace) { ws, role, auth, workspace ->
            val uid = (auth as? AuthState.Authenticated)?.profile?.uid
            if (uid.isNullOrBlank() || ws.isNullOrBlank() || role != com.example.data.auth.RoleUtils.ROLE_OWNER ||
                (workspace?.workspaceId == ws && workspace.ownerUid != uid)) null
            else com.example.data.sync.OwnerVisitKey(ws, uid).takeIf(workspaceRepository::isCurrentOriginalOwner)
        }
        val visits = mutableMapOf<com.example.data.sync.OwnerVisitKey, com.example.data.sync.OwnerVisit>()
        viewModelScope.launch {
            combine(key, ownerVisitForeground, isEffectiveOnline) { owner, foreground, online ->
                Triple(owner, foreground, online)
            }.collectLatest { (owner, foreground, online) ->
                if (!foreground) visits.clear()
                if (!foreground || owner == null || !workspaceRepository.isCurrentOriginalOwner(owner)) {
                    _ownerVisit.value = null
                    return@collectLatest
                }
                val saved = ownerVisitPrefs.getLong(owner.preferenceKey, 0L).takeIf { it > 0L }
                var visit = visits[owner] ?: com.example.data.sync.OwnerVisit(owner, saved, saved,
                    com.example.data.sync.OwnerVisitStatus.LOADING)
                fun show(status: com.example.data.sync.OwnerVisitStatus) {
                    visit = visit.copy(status = status)
                    visits[owner] = visit
                    _ownerVisit.value = visit
                }
                if (!online) {
                    show(com.example.data.sync.OwnerVisitStatus.OFFLINE)
                    return@collectLatest
                }
                show(com.example.data.sync.OwnerVisitStatus.LOADING)

                // Conflate a burst of authoritative listener changes into one serial refresh.
                workspaceRepository.ownerActivityChanges
                    .filter { it == owner.workspaceId }
                    .debounce(1200L)
                    .onStart { emit(owner.workspaceId) }
                    .buffer(kotlinx.coroutines.channels.Channel.CONFLATED)
                    .collect {
                        fun canRefresh() = ownerVisitForeground.value && isEffectiveOnline.value &&
                            workspaceRepository.isCurrentOriginalOwner(owner)
                        if (!canRefresh()) return@collect
                        try {
                            val refresh = workspaceRepository.refreshOwnerVisit(owner, visit.since, ::canRefresh)
                            if (!canRefresh()) return@collect
                            val since = visit.since
                            val recent = if (since == null) emptySet() else refresh.activities
                                .filter { it.availableAt >= since && it.availableAt > 0L }
                                .mapTo(mutableSetOf()) { it.item.id }
                            // The readTime marks the beginning of the verified server read.
                            // Write only after Room commits and only for this online visit.
                            if (!refresh.complete) {
                                visit = visit.copy(recentIds = visit.recentIds + recent, diagnostics = refresh.incompleteSources)
                                android.util.Log.w("TRAC_OWNER_VISIT", "stage=REFRESH category=PARTIAL sources=" +
                                    refresh.incompleteSources.sorted().joinToString(","))
                                show(com.example.data.sync.OwnerVisitStatus.PARTIAL)
                                return@collect
                            }
                            val updated = visit.refreshed(refresh.readTime, recent)
                            val savedCheckpoint = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                if (!canRefresh()) false else ownerVisitPrefs.edit()
                                    .putLong(owner.preferenceKey, checkNotNull(updated.lastUpdated)).commit()
                            }
                            if (!canRefresh()) return@collect
                            if (!savedCheckpoint) {
                                show(com.example.data.sync.OwnerVisitStatus.FAILED)
                            } else {
                                visit = updated
                                show(com.example.data.sync.OwnerVisitStatus.READY)
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            val diagnostic = com.example.data.firebase.OwnerVisitCloud.safeFailure(error)
                            android.util.Log.w("TRAC_OWNER_VISIT", "refresh=" + diagnostic)
                            if (canRefresh()) {
                                visit = visit.copy(diagnostics = setOf(diagnostic))
                                show(com.example.data.sync.OwnerVisitStatus.FAILED)
                            }
                        }
                    }
            }
        }
    }

    init {
        observeOwnerVisits()
        viewModelScope.launch {
            activeWorkspaceId.collect { wsId ->
                printerManager.bindWorkspace(wsId)
                printJobCoordinator.bindWorkspace(wsId)
            }
        }
    }
    val unreadNotificationCount: StateFlow<Int> = notifications
        .map { list -> list.count { !it.isRead } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val confirmedCash: StateFlow<Double> = workspaceRepository.confirmedCash
    val reservedCash: StateFlow<Double> = workspaceRepository.reservedCash
    val confirmedBank: StateFlow<Double> = workspaceRepository.confirmedBank

    private val stage3CashInputs = combine(externalLoans, externalLoanRepayments, settlementRepayments) { loans, loanReps, setReps ->
        Triple(loans, loanReps, setReps)
    }

    // Cash Collections are the receipt source. Entry amountReceived includes non-cash methods.
    val calculatedAvailableAmount: StateFlow<Double> = combine(
        combine(cashPayments, expenses, withdrawals, activeWorkspaceId, jobs) { payments, expenseRows, withdrawalRows, wsId, jobRows ->
            arrayOf<Any?>(payments, expenseRows, withdrawalRows, wsId, jobRows)
        },
        stage3CashInputs
    ) { base, (loans, loanReps, setReps) ->
        @Suppress("UNCHECKED_CAST")
        val payments = base[0] as List<PaymentEntity>
        @Suppress("UNCHECKED_CAST")
        val expenseRows = base[1] as List<ExpenseEntity>
        @Suppress("UNCHECKED_CAST")
        val withdrawalRows = base[2] as List<WithdrawalEntity>
        val wsId = base[3] as String?
        @Suppress("UNCHECKED_CAST")
        val jobRows = base[4] as List<JobEntryEntity>
        if (wsId.isNullOrBlank()) 0.0 else com.example.ui.util.FinancialCalculationEngine.cashAvailableWithStage3(
            payments = payments,
            expenses = expenseRows,
            withdrawals = withdrawalRows,
            scope = com.example.ui.util.FinancialScope(mode = com.example.ui.util.FinancialScopeMode.OVERALL, workspaceId = wsId),
            jobs = jobRows,
            externalLoans = loans,
            externalLoanRepayments = loanReps,
            settlementRepayments = setReps
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val availableAmount: StateFlow<Double> = combine(calculatedAvailableAmount, cashBalanceAdjustments, activeWorkspaceId) { cash, correction, ws ->
        if (ws.isNullOrBlank()) {
            0.0
        } else if (correction.workspaceId == ws && correction.enabled && !correction.loaded) {
            0.0
        } else {
            com.example.ui.util.UnifiedCashProjection.project(
                workspaceId = ws,
                baseCalculatedCash = cash,
                cashState = if (correction.workspaceId == ws) correction else com.example.data.firebase.CashBalanceState()
            ).authoritativeAvailableCash
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val borrowingOverview: StateFlow<com.example.ui.util.WorkspaceBorrowingOverview> = combine(
        combine(availableAmount, reservedCash, activeWorkspaceId) { cash, reserved, wsId -> Triple(cash, reserved, wsId) },
        combine(jobs, expenses, withdrawals, workspaceMembers) { j, e, w, m -> arrayOf<Any>(j, e, w, m) },
        combine(profitShareAllocations, profitShareAllocationDetails, settings) { alloc, details, st -> Triple(alloc, details, st) },
        combine(settlementObligations, borrowingRequests) { obs, reqs -> obs to reqs }
    ) { (cash, reserved, wsId), ledger, config, (obs, reqs) ->
        @Suppress("UNCHECKED_CAST")
        val j = ledger[0] as List<JobEntryEntity>
        @Suppress("UNCHECKED_CAST")
        val e = ledger[1] as List<ExpenseEntity>
        @Suppress("UNCHECKED_CAST")
        val w = ledger[2] as List<WithdrawalEntity>
        @Suppress("UNCHECKED_CAST")
        val m = ledger[3] as List<WorkspaceMember>
        val (alloc, details, st) = config
        val statuses = if (wsId.isNullOrBlank()) emptyList() else com.example.ui.util.FinancialCalculationEngine.calculatePartnerShareAndInvestment(
            jobs = j,
            expenses = e,
            withdrawals = w,
            workspaceMembers = m,
            profitShareAllocations = alloc,
            profitShareAllocationDetails = details,
            scope = com.example.ui.util.FinancialScope(workspaceId = wsId),
            businessName = st.businessName
        )
        val localReserved = reqs.filter { it.status == "APPROVED_RESERVED" }.sumOf { it.reservedAmount }
        com.example.ui.util.PartnerBorrowingCalculator.calculate(
            confirmedCash = cash,
            reservedCash = maxOf(reserved, localReserved),
            statuses = statuses,
            obligations = obs,
            borrowingRequests = reqs
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.ui.util.WorkspaceBorrowingOverview(0.0, 0.0, 0.0, 0.0, 0.0, emptyMap()))

    // Today-specific operational metrics for Home Dashboard
    val todayTotalRecorded: StateFlow<Double> = jobs.map { rows ->
        com.example.ui.util.FinancialCalculationEngine.calculateSummary(rows, emptyList(), emptyList(),
            com.example.ui.util.FinancialScope(mode = com.example.ui.util.FinancialScopeMode.DAILY)).totalRecorded
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val todayJobs: StateFlow<List<JobEntryEntity>> = jobs.map { jobList ->
        val now = System.currentTimeMillis()
        jobList.filter { !com.example.ui.util.FinancialCalculationEngine.isSyntheticPayment(it) &&
            com.example.ui.util.isRecentJobToday(it, now) }
            .sortedWith(com.example.ui.util.RecentJobOrder)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val todayTotalDue: StateFlow<Double> = jobs.map { rows ->
        com.example.ui.util.FinancialCalculationEngine.calculateSummary(rows, emptyList(), emptyList(),
            com.example.ui.util.FinancialScope(mode = com.example.ui.util.FinancialScopeMode.DAILY)).totalDue
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val todayTotalReceived: StateFlow<Double> = jobs.map { rows ->
        com.example.ui.util.FinancialCalculationEngine.calculateSummary(rows, emptyList(), emptyList(),
            com.example.ui.util.FinancialScope(mode = com.example.ui.util.FinancialScopeMode.DAILY)).totalReceived
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val todayTotalExpenses: StateFlow<Double> = expenses.map { expList ->
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val startOfDay = cal.timeInMillis
        cal.apply {
            set(java.util.Calendar.HOUR_OF_DAY, 23)
            set(java.util.Calendar.MINUTE, 59)
            set(java.util.Calendar.SECOND, 59)
            set(java.util.Calendar.MILLISECOND, 999)
        }
        val endOfDay = cal.timeInMillis

        expList.filter { exp ->
            val ts = if (exp.dateTimestamp > 0) exp.dateTimestamp else exp.createdAt
            ts in startOfDay..endOfDay
        }.sumOf { exp ->
            exp.amount
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    val todayAvailableBalance: StateFlow<Double> = combine(
        todayTotalReceived,
        todayTotalExpenses
    ) { rec, exp ->
        rec - exp
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    // Net Balance = Total Received - Total Expenses
    val netBalance: StateFlow<Double> = combine(
        totalReceived,
        totalExpenses
    ) { rec, exp ->
        rec - exp
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    // Balance Sheet Financial Scope State & Engine
    private val _balanceSheetScope = MutableStateFlow(
        com.example.ui.util.FinancialScope(mode = com.example.ui.util.FinancialScopeMode.OVERALL)
    )
    val balanceSheetScope: StateFlow<com.example.ui.util.FinancialScope> = _balanceSheetScope.asStateFlow()

    fun updateBalanceSheetScope(scope: com.example.ui.util.FinancialScope) {
        _balanceSheetScope.value = scope
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val balanceSheetSummary: StateFlow<com.example.ui.util.FinancialSummary> = combine(
        combine(
            jobs,
            expenses,
            withdrawals,
            cashPayments,
            balanceSheetScope
        ) { jList, eList, wList, pList, sc ->
            val ledgerScope = sc.copy(workspaceId = sc.workspaceId.ifBlank {
                (jList.map { it.workspaceId } + eList.map { it.workspaceId } + wList.map { it.workspaceId } +
                    pList.map { it.workspaceId }).filter { it.isNotBlank() }.distinct().singleOrNull().orEmpty()
            })
            ledgerScope to com.example.ui.util.FinancialCalculationEngine.calculateSummary(jList, eList, wList, ledgerScope, pList)
        }, cashBalanceAdjustments
    ) { (sc, summary), correction ->
        summary.copy(availableBalance = com.example.ui.util.FinancialCalculationEngine.roundMoney(summary.availableBalance +
            com.example.ui.util.FinancialCalculationEngine.cashAdjustmentDelta(correction.edits, sc)))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.ui.util.FinancialSummary())

    // Read-only reporting projection state (defaults to current IST calendar month)
    private val _selectedReportingPeriod = MutableStateFlow(
        com.example.data.reporting.ReportPeriodSpec.defaultCurrentIstMonth()
    )
    val selectedReportingPeriod: StateFlow<com.example.data.reporting.ReportPeriodSpec> = _selectedReportingPeriod.asStateFlow()

    fun updateReportingPeriod(spec: com.example.data.reporting.ReportPeriodSpec) {
        _selectedReportingPeriod.value = spec
    }

    private var draftActorUid: String? = null

    init {
        // Start listening to Firebase Auth state
        authRepository.startListening()

        viewModelScope.launch {
            kotlinx.coroutines.delay(2500L)
            _isStartupAuthResolved.value = true
        }

        viewModelScope.launch {
            authState.collectLatest { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        _isStartupAuthResolved.value = true
                        val prof = state.profile
                        if (draftActorUid != prof.uid) {
                            _newEntryDraft.value = null
                            setBottomTab(BottomTab.HOME)
                            draftActorUid = prof.uid
                        }
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val initialized = awaitWorkspaceRequest { workspaceRepository.initializeForUser(prof) }
                            loadAvailableWorkspaces()
                            if (initialized.isSuccess && isEffectiveOnline.value) workspaceRepository.pushUnsyncedToCloud(isOnline = true)
                        }
                    }
                    is AuthState.Unauthenticated -> {
                        _isStartupAuthResolved.value = true
                        // Stop real-time listeners on logout
                        workspaceRepository.stopWorkspaceListeners()
                        _newEntryDraft.value = null
                        draftActorUid = null
                    }
                    is AuthState.Error -> {
                        _isStartupAuthResolved.value = true
                    }
                    is AuthState.CodeSent -> {
                        _isStartupAuthResolved.value = true
                    }
                    else -> Unit
                }
            }
        }

        // Automatically push to cloud whenever network comes back online
        viewModelScope.launch {
            isEffectiveOnline.collect { online ->
                if (online) {
                    val profile = currentUserProfile.value
                    if (profile != null) {
                        val verified = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                        loadAvailableWorkspaces()
                        if (verified.isSuccess && workspaceInitState.value is WorkspaceInitState.Ready &&
                            currentUserProfile.value?.uid == profile.uid) pushUnsyncedToCloud()
                    }
                }
            }
        }
    }

    fun setBottomTab(tab: BottomTab) {
        _currentTab.value = tab
        _currentReportSubPage.value = ReportSubPage.MENU
        _currentAccountSubPage.value = AccountSubPage.MAIN
    }

    fun setReportSubPage(subPage: ReportSubPage) {
        _currentReportSubPage.value = subPage
    }

    fun setAccountSubPage(subPage: AccountSubPage) {
        _currentAccountSubPage.value = subPage
    }

    fun toggleSimulatedOffline(forceOffline: Boolean) {
        _simulatedOffline.value = forceOffline
        if (!forceOffline) {
            pushUnsyncedToCloud()
        }
    }

    // --- Draft Management ---

    private val PREFS_PERSON_LOCK = "trac_owner_person_lock"

    fun getOwnerLockedPersonUid(ownerUid: String, workspaceId: String): String {
        if (ownerUid.isBlank() || workspaceId.isBlank()) return ""
        val prefs = getApplication<Application>().getSharedPreferences(PREFS_PERSON_LOCK, Context.MODE_PRIVATE)
        return prefs.getString("${ownerUid}_${workspaceId}", "") ?: ""
    }

    fun setOwnerLockedPersonUid(ownerUid: String, workspaceId: String, lockedUid: String) {
        if (ownerUid.isBlank() || workspaceId.isBlank()) return
        val prefs = getApplication<Application>().getSharedPreferences(PREFS_PERSON_LOCK, Context.MODE_PRIVATE)
        if (lockedUid.isBlank()) {
            prefs.edit().remove("${ownerUid}_${workspaceId}").apply()
        } else {
            prefs.edit().putString("${ownerUid}_${workspaceId}", lockedUid).apply()
        }
    }

    fun getPersonalHourlyRate(personUid: String? = null): Double {
        val targetUid = personUid?.ifBlank { null } ?: currentUid ?: ""
        val wsId = settings.value.workspaceId
        val rate = workspaceRepository.getPersonalHourlyRate(wsId, targetUid)
        if (rate > 0.0 && rate != 1100.0) return rate
        if (targetUid == currentUid && isCollaborationOwner.value && settings.value.defaultHourlyRate > 0.0) {
            return settings.value.defaultHourlyRate
        }
        return rate
    }

    fun updatePersonalHourlyRate(rate: Double, targetUid: String? = null, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            val uid = targetUid?.ifBlank { null } ?: currentUid ?: ""
            val wsId = settings.value.workspaceId
            workspaceRepository.setPersonalHourlyRate(rate, wsId, uid)
            onComplete()
        }
    }

    fun updateNewEntryDraft(draft: NewEntryDraft) {
        _newEntryDraft.value = draft
    }

    fun clearNewEntryDraft() {
        val set = settings.value
        val ownTractors = tractors.value.filter { it.workspaceId == set.workspaceId }
        val isValidLockedTractor = set.lockedTractorLabel.isNotBlank() && tractors.value.any { it.label == set.lockedTractorLabel }
        val defaultTrac = if (isValidLockedTractor) set.lockedTractorLabel else (ownTractors.firstOrNull()?.label ?: "")

        val isOwner = isCollaborationOwner.value
        val currentOwnerUid = currentUid ?: ""
        val wsId = set.workspaceId
        val ownerName = set.ownerName.ifBlank { set.activePartnerName.ifBlank { "Owner" } }

        var resolvedUid = currentOwnerUid
        var resolvedName = workspaceMembers.value.firstOrNull { it.uid == currentOwnerUid && it.workspaceId == wsId }
            ?.displayName.orEmpty().ifBlank { if (isOwner) ownerName else set.activePartnerName.ifBlank { "Partner" } }
        var isPersonLocked = false

        if (isOwner || currentUserRole.value == com.example.data.auth.RoleUtils.ROLE_PARTNER) {
            val lockedUid = getOwnerLockedPersonUid(currentOwnerUid, wsId)
            if (lockedUid.isNotBlank()) {
                if (lockedUid == currentOwnerUid) {
                    resolvedUid = currentOwnerUid
                    resolvedName = workspaceMembers.value.firstOrNull { it.uid == currentOwnerUid && it.workspaceId == wsId }
                        ?.displayName.orEmpty().ifBlank { resolvedName }
                    isPersonLocked = true
                } else {
                    val partner = workspaceMembers.value.firstOrNull { it.status.equals("active", ignoreCase = true) && it.uid == lockedUid }
                    if (partner != null) {
                        resolvedUid = partner.uid
                        resolvedName = partner.displayName?.ifBlank { null } ?: partner.phoneNumber ?: "Partner"
                        isPersonLocked = true
                    } else {
                        // Locked partner is no longer active in workspace -> automatically invalidate
                        setOwnerLockedPersonUid(currentOwnerUid, wsId, "")
                        resolvedUid = currentOwnerUid
                        resolvedName = ownerName
                        isPersonLocked = false
                    }
                }
            }
        } else {
            resolvedUid = currentOwnerUid
            resolvedName = set.activePartnerName.ifBlank { "Partner" }
            isPersonLocked = false
        }

        val resolvedRate = getPersonalHourlyRate(resolvedUid)

        _newEntryDraft.value = NewEntryDraft.createDefault(
            defaultTractor = defaultTrac,
            lockedTractor = if (isValidLockedTractor) set.lockedTractorLabel else "",
            defaultHourlyRate = resolvedRate,
            defaultPersonUid = resolvedUid,
            defaultPersonName = resolvedName,
            lockedPersonUid = if (isPersonLocked) resolvedUid else "",
            lockedPersonName = if (isPersonLocked) resolvedName else ""
        )
    }

    // --- Actions ---

    fun saveJobEntry(
        job: JobEntryEntity,
        linkedExpense: ExpenseEntity? = null,
        linkedExpenses: List<ExpenseEntity> = emptyList(),
        createNewCustomer: Boolean = false,
        expectedEditBase: JobEntryEntity? = null,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {},
        onSavedJob: ((JobEntryEntity) -> Unit)? = null
    ) {
        if (_isSavingJob.value) return
        if (com.example.data.auth.AuthorizationManager.isAccountBlocked()) {
            onError("Account access is suspended or expired by administration")
            return
        }
        val isEditing = expectedEditBase != null

        val isHistorical = job.isHistorical
        if (!isEditing && isHistorical && !com.example.data.auth.AuthorizationManager.canCreateOldEntry(isCollaborationOwner.value, currentUserRole.value)) {
            val isTamil = settings.value.language.equals("TA", ignoreCase = true)
            onError(if (isTamil) "உரிமையாளரும் பங்குதாரர்களும் மட்டுமே பழைய பதிவை உருவாக்க முடியும்" else "Only the workspace Owner and Partners can create Old Entries")
            return
        }
        if (!isEditing && !isHistorical && !com.example.data.auth.AuthorizationManager.canCreateNewEntry(isCollaborationOwner.value)) {
            onError("New entry creation is restricted by administration")
            return
        }
        if (!isEditing && !isCollaborationOwner.value) {
            val myUid = currentUid ?: ""
            if (job.createdByUid.isNotBlank() && job.createdByUid != myUid) {
                onError("Unauthorized: You can only create entries for yourself")
                return
            }
        }
        _isSavingJob.value = true
        viewModelScope.launch {
            try {
                val savedId = workspaceRepository.saveJobEntry(job, linkedExpense, linkedExpenses, createNewCustomer, expectedEditBase)
                val wsId = activeWorkspaceId.value.orEmpty().ifBlank { job.workspaceId }
                val persistedJob = if (onSavedJob != null) {
                    runCatching {
                        database.jobEntryDao().getJobById(wsId, savedId)
                    }.getOrNull() ?: job.copy(id = savedId, workspaceId = wsId, isSynced = false)
                } else null
                clearNewEntryDraft()
                _syncMessage.value = "Saved on this device; cloud sync pending"
                _isSavingJob.value = false
                if (persistedJob != null) {
                    onSavedJob?.invoke(persistedJob)
                }
                onSuccess()
            } catch (e: Exception) {
                _isSavingJob.value = false
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name ?: "SYNC_FAILED"
                val errorMsg = e.message ?: "Failed to save job entry"
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
                android.util.Log.e("TRAC_ENTRY", "Error saving entry: $code $errorMsg", e)
                onError(errorMsg)
            }
        }
    }

    fun deleteJob(job: JobEntryEntity, onResult: (String) -> Unit = {}) {
        // Use the same membership/workspace check as the visible Delete action.
        if (!canDeleteEntry(job)) {
            _syncMessage.value = "Unauthorized: You cannot delete this entry"
            onResult(_syncMessage.value)
            return
        }

        viewModelScope.launch {
            try {
                workspaceRepository.deleteJob(job)
                _syncMessage.value = "Entry removed locally; cloud deletion remains pending until confirmed"
                onResult(_syncMessage.value)
            } catch (e: Exception) {
                _syncMessage.value = e.message ?: "Entry deletion failed; refresh and retry"
                onResult(_syncMessage.value)
                android.util.Log.w("TRAC_ENTRY", "Entry deletion blocked: ${e.message}")
            }
        }
    }

    suspend fun getExpensesForJob(jobId: Long): List<ExpenseEntity> = workspaceRepository.getExpensesForJob(jobId)

    fun addExpense(expense: ExpenseEntity, onSuccess: () -> Unit = {}) =
        addExpenseConfirmed(expense, onSuccess, {})

    fun updateExpense(expense: ExpenseEntity, onSuccess: () -> Unit = {}) =
        queueExpense(expense, null, true, onSuccess, {})

    fun addExpenseConfirmed(expense: ExpenseEntity, onQueued: () -> Unit, onError: (String) -> Unit) =
        queueExpense(expense, null, false, onQueued, onError)

    fun updateExpenseWithBase(original: ExpenseEntity, expense: ExpenseEntity,
        onQueued: () -> Unit, onError: (String) -> Unit) =
        queueExpense(expense, original, true, onQueued, onError)

    private fun queueExpense(expense: ExpenseEntity, original: ExpenseEntity?, editing: Boolean,
        onQueued: () -> Unit, onError: (String) -> Unit) {
        if (!FinancialFeatureAvailability.canChangeExpense(expense) || (original != null && !FinancialFeatureAvailability.canChangeExpense(original))) {
            onError(loanTransactionsPausedMessage())
            return
        }
        // Bind the click to its account/workspace before dispatching asynchronous work.
        val actor = currentUid.orEmpty()
        val workspace = activeWorkspaceId.value.orEmpty()
        if (!com.example.data.auth.AuthorizationManager.canViewExpenses(isCollaborationOwner.value, role = currentUserRole.value)) {
            _syncMessage.value = "Expense operations restricted by administration"
            onError(_syncMessage.value)
            return
        }
        viewModelScope.launch {
            try {
                if (editing) workspaceRepository.updateExpense(expense, original, actor, workspace)
                else workspaceRepository.addExpense(expense, actor, workspace)
                _syncMessage.value = "Expense saved on this device; cloud sync pending"
                onQueued()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (e: Exception) {
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name ?: "SYNC_FAILED"
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
                android.util.Log.e("TRAC_FIRESTORE", "Local expense save failed: $code ${e.message}", e)
                onError(_syncMessage.value)
            }
        }
    }

    fun deleteExpense(expense: ExpenseEntity, onQueued: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!FinancialFeatureAvailability.canChangeExpense(expense)) {
            onError(loanTransactionsPausedMessage())
            return
        }
        if (!com.example.data.auth.AuthorizationManager.canViewExpenses(isCollaborationOwner.value, role = currentUserRole.value)) {
            _syncMessage.value = "Expense deletion restricted by administration"
            onError("Expense deletion restricted by administration")
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.deleteExpense(expense)
                onQueued()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud delete expense failed: ${e.message}")
                onError(e.message ?: "Expense deletion could not be saved")
            }
        }
    }

    fun addWithdrawal(
        withdrawal: WithdrawalEntity,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!com.example.data.auth.AuthorizationManager.canViewWithdrawals(isCollaborationOwner.value, role = currentUserRole.value)) {
            onError("Withdrawal operations restricted by administration")
            return
        }

        // 1. Authoritative Actor Authentication
        val actorUid = currentUid?.ifBlank { null }
            ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        if (actorUid.isNullOrBlank()) {
            onError("User is not authenticated")
            return
        }

        // 2. Authoritative Actor Role from Workspace Membership
        val members = workspaceMembers.value
        val wsId = activeWorkspaceId.value?.ifBlank { null } ?: withdrawal.workspaceId
        val actorMember = members.firstOrNull {
            it.uid == actorUid && (it.status.isBlank() || it.status.equals("active", ignoreCase = true))
        }
        val isOwner = isCollaborationOwner.value || actorMember?.role?.equals("owner", ignoreCase = true) == true
        val actorRole = if (isOwner) {
            com.example.data.auth.RoleUtils.ROLE_OWNER
        } else {
            actorMember?.role?.takeIf { it.isNotBlank() }?.let { com.example.data.auth.RoleUtils.normalizeRole(it) }
                ?: com.example.data.auth.RoleUtils.normalizeRole(currentUserRole.value)
        }

        val targetUid = withdrawal.targetPartnerUid.trim().ifBlank { actorUid }

        // 4. Centralized Identity & Role Authorization Gate BEFORE Room insertion
        val isAuthorized = com.example.data.auth.AuthorizationManager.canCreateWithdrawal(
            actorUid = actorUid,
            actorRole = actorRole,
            targetUid = targetUid,
            workspaceId = wsId,
            workspaceMembers = members
        )

        if (!isAuthorized) {
            val errorMsg = if (actorRole == com.example.data.auth.RoleUtils.ROLE_PARTNER) {
                "Unauthorized: Partners can only take withdrawals for themselves"
            } else if (actorRole == com.example.data.auth.RoleUtils.ROLE_OPERATOR) {
                "Unauthorized: Operators cannot create withdrawals"
            } else {
                "Unauthorized: Withdrawal not permitted for this member"
            }
            onError(errorMsg)
            return
        }

        // 5. Stamp Immutable Audit Identity onto the Entity
        val stampedWithdrawal = withdrawal.copy(
            createdByUid = actorUid,
            createdByRole = actorRole,
            targetPartnerUid = targetUid
        )

        // 6. Numeric and Available Balance Checks
        val currentAvailable = availableAmount.value
        if (stampedWithdrawal.amount <= 0) {
            onError("Withdrawal amount must be greater than ₹0")
            return
        }
        if (currentAvailable <= 0.0) {
            onError("No business balance available. Please collect due amount first.")
            return
        }
        if (stampedWithdrawal.amount > currentAvailable) {
            onError("Insufficient business balance. Please collect due amount first.")
            return
        }

        // 7. Dispatch Persistence
        viewModelScope.launch {
            try {
                workspaceRepository.addWithdrawal(stampedWithdrawal)
                _syncMessage.value = "Withdrawal saved on this device; cloud sync pending"
                onSuccess()
            } catch (e: SecurityException) {
                onError(e.message ?: "Withdrawal rejected by security policy")
            } catch (e: IllegalStateException) {
                onError(e.message ?: "Insufficient available balance")
            } catch (e: IllegalArgumentException) {
                onError(e.message ?: "Invalid withdrawal amount")
            } catch (e: Exception) {
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name ?: "SYNC_FAILED"
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
                android.util.Log.e("TRAC_FIRESTORE", "Cloud sync failed for withdrawal: $code ${e.message}", e)
                onError(e.message ?: "Withdrawal was not saved")
            }
        }
    }

    fun deleteWithdrawal(withdrawal: WithdrawalEntity) {
        if (!com.example.data.auth.AuthorizationManager.canViewWithdrawals(isCollaborationOwner.value, role = currentUserRole.value)) {
            _syncMessage.value = "Withdrawal deletion restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.deleteWithdrawal(withdrawal)
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud delete withdrawal failed: ${e.message}")
            }
        }
    }

    private fun loanTransactionsPausedMessage(): String = FinancialFeatureAvailability.comingSoon(
        settings.value.language.equals("TA", ignoreCase = true)
    )

    fun canManageExternalLoans(): Boolean =
        com.example.data.auth.AuthorizationManager.canManageExternalLoans(isCollaborationOwner.value, currentUserRole.value)

    fun recordExternalLoan(
        lenderName: String,
        principalAmount: Double,
        interestAmount: Double,
        destination: String,
        note: String,
        loanDateMillis: Long = System.currentTimeMillis(),
        onSuccess: (Long) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        if (!canManageExternalLoans()) {
            onError("External loans are restricted to Owner and Partner")
            return
        }
        viewModelScope.launch {
            try {
                val id = workspaceRepository.recordExternalLoan(lenderName, principalAmount, interestAmount, destination, note, loanDateMillis)
                _syncMessage.value = "External loan saved on this device; cloud sync pending"
                onSuccess(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to record external loan")
            }
        }
    }

    fun recordExternalLoanRepayment(
        loanId: Long,
        principalPaid: Double,
        interestPaid: Double,
        source: String,
        note: String,
        repaidAt: Long = System.currentTimeMillis(),
        onSuccess: (Long) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        if (!canManageExternalLoans()) {
            onError("External loan repayments are restricted to Owner and Partner")
            return
        }
        viewModelScope.launch {
            try {
                val id = workspaceRepository.recordExternalLoanRepayment(loanId, principalPaid, interestPaid, source, note, repaidAt)
                _syncMessage.value = "Loan repayment saved on this device; cloud sync pending"
                onSuccess(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to record loan repayment")
            }
        }
    }

    fun requestBorrowing(
        sourceType: String,
        lendingPartnerUid: String,
        amount: Double,
        note: String,
        targetBorrowerUid: String = "",
        onSuccess: (Long) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        if (!com.example.data.auth.AuthorizationManager.canViewWithdrawals(isCollaborationOwner.value, role = currentUserRole.value)) {
            onError("Borrowing is restricted for this role")
            return
        }
        viewModelScope.launch {
            try {
                val id = workspaceRepository.requestBorrowing(sourceType, lendingPartnerUid, amount, note, targetBorrowerUid)
                _syncMessage.value = if (sourceType == "BUSINESS_ONLY") {
                    "Business borrow saved on this device; cloud sync pending"
                } else {
                    "Borrowing request sent for lending partner approval"
                }
                onSuccess(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Borrowing request failed")
            }
        }
    }

    fun approveAndReserveBorrowing(requestId: Long, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.approveAndReserveBorrowing(requestId)
                _syncMessage.value = "Borrowing request approved & funds reserved"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to approve borrowing request")
            }
        }
    }

    fun executeApprovedBorrowing(requestId: Long, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.executeApprovedBorrowing(requestId)
                _syncMessage.value = "Approved borrow executed; cloud sync pending"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to execute approved borrow")
            }
        }
    }

    fun rejectBorrowingRequest(requestId: Long, reason: String = "", onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.rejectBorrowingRequest(requestId, reason)
                _syncMessage.value = "Borrowing request rejected"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to reject borrowing request")
            }
        }
    }

    fun cancelBorrowingRequest(requestId: Long, reason: String = "", onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.cancelBorrowingRequest(requestId, reason)
                _syncMessage.value = "Borrowing request cancelled"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to cancel borrowing request")
            }
        }
    }

    fun recordSettlementRepayment(
        obligationId: Long,
        amount: Double,
        mode: String,
        note: String,
        paidAt: Long = System.currentTimeMillis(),
        onSuccess: (Long) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!FinancialFeatureAvailability.newLoanTransactionsEnabled) {
            onError(loanTransactionsPausedMessage())
            return
        }
        viewModelScope.launch {
            try {
                val id = workspaceRepository.recordSettlementRepayment(obligationId, amount, mode, note, paidAt)
                _syncMessage.value = "Settlement repayment recorded; awaiting confirmation"
                onSuccess(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to record settlement repayment")
            }
        }
    }

    fun confirmSettlementRepayment(repaymentId: Long, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.confirmSettlementRepayment(repaymentId)
                _syncMessage.value = "Settlement repayment confirmed"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to confirm repayment")
            }
        }
    }

    fun rejectSettlementRepayment(repaymentId: Long, reason: String = "", onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.rejectSettlementRepayment(repaymentId, reason)
                _syncMessage.value = "Settlement repayment rejected"
                onSuccess()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                onError(e.message ?: "Failed to reject repayment")
            }
        }
    }

    fun markNotificationRead(notificationId: String) {
        val wsId = activeWorkspaceId.value ?: return
        viewModelScope.launch {
            workspaceRepository.markNotificationRead(wsId, notificationId)
        }
    }

    fun markAllNotificationsRead() {
        val wsId = activeWorkspaceId.value ?: return
        viewModelScope.launch {
            workspaceRepository.markAllNotificationsRead(wsId)
        }
    }

    fun updateCustomer(customer: CustomerEntity, editBase: CustomerEntity? = null, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.updateCustomer(customer, editBase)
                onSuccess()
            } catch (e: Exception) {
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name ?: "SYNC_FAILED"
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
                android.util.Log.e("TRAC_FIRESTORE", "Cloud update customer failed: $code ${e.message}", e)
            }
        }
    }

    val allPayments: StateFlow<List<PaymentEntity>> = combine(cashPayments, customers, jobs) { rows, profiles, sources ->
        com.example.ui.util.CustomerIdentity.payments(rows, profiles, sources)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val reportingCoreLedgerFlow = combine(
        activeWorkspaceId,
        settings,
        jobs,
        allPayments,
        customers
    ) { wsId, st, jList, pList, cList ->
        Triple(wsId.orEmpty(), st, Triple(jList, pList, cList))
    }

    private val reportingOutflowsAndMembersFlow = combine(
        expenses,
        withdrawals,
        partners,
        workspaceMembers,
        pendingActions
    ) { eList, wList, pList, mList, ops ->
        Triple(eList to wList, pList to mList, ops)
    }

    private val reportingAllocationAndCashFlow = combine(
        profitShareAllocations,
        profitShareAllocationDetails,
        cashBalanceAdjustments,
        borrowingOverview
    ) { allocs, details, cashState, borrow ->
        Triple(allocs to details, cashState, borrow)
    }

    private val reportingStage3Flow = combine(
        externalLoans,
        externalLoanRepayments,
        settlementRepayments,
        borrowingRequests,
        settlementObligations
    ) { loans, loanReps, setReps, reqs, obs ->
        Triple(loans to loanReps, setReps, reqs to obs)
    }

    val reportingSnapshotInput: StateFlow<com.example.data.reporting.ReportingSnapshotInput> = combine(
        reportingCoreLedgerFlow,
        reportingOutflowsAndMembersFlow,
        reportingAllocationAndCashFlow,
        reportingStage3Flow
    ) { core, outflows, allocCash, stage3 ->
        val (wsId, st, ledgerTriple) = core
        val (jList, pList, cList) = ledgerTriple
        val (expWd, partnerMember, ops) = outflows
        val (eList, wList) = expWd
        val (ptList, mList) = partnerMember
        val (allocPair, cashState, borrow) = allocCash
        val (allocs, details) = allocPair
        val (loanPair, setReps, reqObPair) = stage3
        val (loans, loanReps) = loanPair
        val (reqs, obs) = reqObPair
        val resolvedWsId = wsId.ifBlank { st.workspaceId }
        val wsScopedCash = if (cashState.workspaceId == resolvedWsId) cashState else com.example.data.firebase.CashBalanceState()

        com.example.data.reporting.ReportingSnapshotInput(
            workspaceId = resolvedWsId,
            businessName = st.businessName,
            currency = st.currency,
            isTamil = st.language.equals("TA", ignoreCase = true),
            jobs = jList,
            payments = pList,
            customers = cList,
            expenses = eList,
            withdrawals = wList,
            partners = ptList,
            workspaceMembers = mList,
            profitShareAllocations = allocs,
            profitShareAllocationDetails = details,
            cashBalanceState = wsScopedCash,
            pendingOperations = ops,
            externalLoans = loans,
            externalLoanRepayments = loanReps,
            settlementRepayments = setReps,
            borrowingRequests = reqs,
            settlementObligations = obs,
            reservedCash = borrow.reservedCash
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        com.example.data.reporting.ReportingSnapshotInput(workspaceId = "")
    )

    val monthlyBusinessStatement: StateFlow<com.example.data.reporting.MonthlyBusinessStatementSnapshot> = combine(
        reportingSnapshotInput,
        selectedReportingPeriod
    ) { input, period ->
        com.example.data.reporting.ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = input,
            periodSpec = period
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        com.example.data.reporting.ReportingProjectionEngine.projectMonthlyBusinessStatement(
            input = com.example.data.reporting.ReportingSnapshotInput(workspaceId = ""),
            periodSpec = com.example.data.reporting.ReportPeriodSpec.defaultCurrentIstMonth()
        )
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val checklistItems: StateFlow<List<ChecklistItemEntity>> = authorizedWorkspaceId.flatMapLatest { wsId ->
        val target = wsId
        if (target.isNullOrBlank()) MutableStateFlow(emptyList())
        else workspaceRepository.getChecklistFlow(target)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addChecklistItem(text: String) {
        viewModelScope.launch {
            val wsId = activeWorkspaceId.value ?: personalWorkspaceId.value ?: ""
            if (wsId.isNotBlank()) {
                workspaceRepository.addChecklistItem(text, wsId)
            }
        }
    }

    fun toggleChecklistItem(item: ChecklistItemEntity) {
        viewModelScope.launch {
            workspaceRepository.updateChecklistItem(item.copy(isChecked = !item.isChecked))
        }
    }

    fun deleteChecklistItem(item: ChecklistItemEntity) {
        viewModelScope.launch {
            workspaceRepository.deleteChecklistItem(item)
        }
    }

    fun recordCustomerPayment(
        customer: CustomerEntity,
        amount: Double,
        dateTimestamp: Long,
        paymentMethod: String,
        note: String,
        collectedByUid: String = "",
        collectedByName: String = "",
        collectedByRole: String = "",
        onSuccess: () -> Unit = {},
        onSavedPayment: ((PaymentEntity) -> Unit)? = null
    ) {
        if (!canCollectPayment()) {
            _syncMessage.value = "Payment collection is restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                val savedPaymentId = workspaceRepository.recordCustomerPayment(
                    customer = customer,
                    amount = amount,
                    dateTimestamp = dateTimestamp,
                    paymentMethod = paymentMethod,
                    note = note,
                    operatorName = settings.value.activePartnerName,
                    collectedByUid = collectedByUid,
                    collectedByName = collectedByName,
                    collectedByRole = collectedByRole
                )
                val wsId = activeWorkspaceId.value.orEmpty().ifBlank { customer.workspaceId }
                val persistedPayment = if (onSavedPayment != null) {
                    runCatching {
                        database.paymentDao().getPaymentById(wsId, savedPaymentId)
                    }.getOrNull() ?: PaymentEntity(
                        id = savedPaymentId,
                        workspaceId = wsId,
                        customerId = customer.id,
                        customerName = customer.name,
                        amount = amount,
                        paymentMethod = paymentMethod,
                        notes = note,
                        collectedByUid = currentUid.orEmpty(),
                        collectedByName = settings.value.activePartnerName,
                        collectedByRole = currentUserRole.value,
                        collectorUid = collectedByUid.ifBlank { currentUid.orEmpty() },
                        collectorName = collectedByName.ifBlank { settings.value.activePartnerName },
                        collectorRole = collectedByRole.ifBlank { currentUserRole.value },
                        collectedAt = dateTimestamp,
                        createdAt = System.currentTimeMillis(),
                        isSynced = false,
                        status = "ACTIVE"
                    )
                } else null
                _syncMessage.value = "Collection saved on this device; cloud sync pending"
                if (persistedPayment != null) {
                    onSavedPayment?.invoke(persistedPayment)
                }
                onSuccess()
            } catch (e: Exception) {
                val code = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name ?: "SYNC_FAILED"
                android.util.Log.e("TRAC_FIRESTORE", "Cloud payment recording failed: $code ${e.message}", e)
                _syncMessage.value = if (e is com.example.data.sync.SavedCollectionAmountsNeedReview) {
                    if (settings.value.language.equals("TA", true)) "பணத்தைப் பதிவு செய்வதற்கு முன் சேமிக்கப்பட்ட வேலைத் தொகைகளைச் சரிபார்க்கவும்."
                    else "Review the saved job amounts before collecting this payment."
                } else "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun deleteCustomer(customer: CustomerEntity, onSuccess: () -> Unit = {}) {
        if (!canDeleteCustomer()) {
            _syncMessage.value = "Customer deletion is restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.deleteCustomer(customer)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud delete customer failed: ${e.message}")
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun addTractor(tractor: TractorEntity, onSuccess: () -> Unit = {}) {
        if (!canManageTractors()) {
            _syncMessage.value = "Tractor fleet operations restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.addTractor(tractor)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud add tractor failed: ${e.message}")
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun updateTractor(tractor: TractorEntity, onSuccess: () -> Unit = {}) {
        if (!canManageTractors()) {
            _syncMessage.value = "Tractor fleet operations restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.updateTractor(tractor)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud update tractor failed: ${e.message}")
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun deleteTractor(tractor: TractorEntity) {
        if (!canManageTractors()) {
            _syncMessage.value = "Tractor fleet operations restricted by administration"
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.deleteTractor(tractor)
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud delete tractor failed: ${e.message}")
            }
        }
    }

    fun addPartner(
        partner: PartnerEntity,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!canManagePartners()) {
            onError("Partner management is restricted by administration")
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            val res = workspaceRepository.addPartnerDirectly(partner.name, partner.phone, partner.role)
            _isSyncing.value = false
            when (res) {
                is WorkspaceRepository.DirectAddPartnerResult.Success -> {
                    onSuccess()
                }
                is WorkspaceRepository.DirectAddPartnerResult.AccountNotRegistered -> {
                    onError(res.message)
                }
                is WorkspaceRepository.DirectAddPartnerResult.Error -> {
                    onError(res.message)
                }
            }
        }
    }

    fun addPartnerDirectly(
        name: String,
        phone: String,
        role: String,
        onResult: (Boolean, String) -> Unit
    ) {
        if (!canManagePartners()) {
            onResult(false, "Partner management is restricted to the workspace Owner")
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            val res = workspaceRepository.addPartnerDirectly(name, phone, role)
            _isSyncing.value = false
            when (res) {
                is WorkspaceRepository.DirectAddPartnerResult.Success -> {
                    onResult(true, "Partner connected successfully!")
                }
                is WorkspaceRepository.DirectAddPartnerResult.AccountNotRegistered -> {
                    onResult(false, res.message)
                }
                is WorkspaceRepository.DirectAddPartnerResult.Error -> {
                    onResult(false, res.message)
                }
            }
        }
    }

    fun updatePartner(partner: PartnerEntity, onSuccess: () -> Unit = {}) {
        if (!canManagePartners()) return
        viewModelScope.launch {
            try {
                workspaceRepository.updatePartner(partner)
                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud update partner failed: ${e.message}")
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun deletePartner(partner: PartnerEntity, partnerUid: String? = null, onComplete: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!canManagePartners()) {
            onError("Only Owner may remove member access")
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.removePartner(partner, partnerUid)
                onComplete()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Delete partner failed: ${e.message}")
                _syncMessage.value = "Member removal failed: ${e.message ?: "refresh and retry"}"
                onError(_syncMessage.value)
            }
        }
    }

    fun removePendingPartnerInvitation(
        pending: com.example.data.firebase.WorkspaceMember,
        onResult: (WorkspaceRepository.PendingInvitationCleanupResult) -> Unit = {}
    ) {
        val actorUid = currentUid.orEmpty()
        val role = if (isCollaborationOwner.value) "Owner" else activeWorkspaceMembers.value
            .firstOrNull { it.uid == actorUid && it.status.equals("active", true) }?.role.orEmpty()
        if (!com.example.data.auth.canCleanupPendingInvitation(pending, activeWorkspaceId.value.orEmpty(), actorUid, role)) {
            onResult(WorkspaceRepository.PendingInvitationCleanupResult.Rejected("This pending record is not yours to manage in the active workspace"))
            return
        }
        viewModelScope.launch {
            _isSyncing.value = true
            val result = try {
                workspaceRepository.removePendingPartnerInvitation(pending)
            } catch (e: Exception) {
                WorkspaceRepository.PendingInvitationCleanupResult.Failed(
                    e.message ?: "Pending invitation cleanup failed"
                )
            } finally {
                _isSyncing.value = false
            }
            onResult(result)
        }
    }

    fun leavePartnership(ownerWorkspaceId: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                workspaceRepository.leaveCollaborationGroup(ownerWorkspaceId)
                onComplete()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Leave partnership failed: ${e.message}")
                onComplete()
            }
        }
    }

    fun setActivePartner(partner: PartnerEntity) {
        viewModelScope.launch {
            val current = settings.value
            val updated = current.copy(
                activePartnerName = "${partner.name} (${partner.role})",
                activePartnerPhone = partner.phone
            )
            workspaceRepository.updateSettings(updated)
        }
    }

    fun updatePartnerPercentages(percentages: Map<String, Int>, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        if (!isCollaborationOwner.value) {
            onError("Only the business owner can configure profit-share percentages")
            return
        }
        val total = percentages.values.sum()
        if (total != 100) {
            onError("Total percentage allocation must equal exactly 100%")
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.updatePartnerPercentages(percentages)
                onSuccess()
            } catch (e: Exception) {
                onError(e.message ?: "Failed to update percentages")
            }
        }
    }

    fun updateProfitShareAllocations(
        allocations: Map<String, Int>,
        participantDetails: Map<String, com.example.data.firebase.ProfitShareAllocation> = emptyMap(),
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!isCollaborationOwner.value) {
            onError("Only the business owner can configure profit-share allocations")
            return
        }
        val total = allocations.values.sum()
        if (total != 100) {
            onError("Total percentage allocation must equal exactly 100%")
            return
        }
        // Validate that all allocated UIDs are active members (not operators)
        val members = workspaceMembers.value
        val invalidUids = allocations.keys.filter { uid ->
            val member = members.find { it.uid == uid }
            member == null || (member.status.isNotBlank() && !member.status.equals("active", ignoreCase = true)) ||
                com.example.data.auth.RoleUtils.normalizeRole(member.role) == com.example.data.auth.RoleUtils.ROLE_OPERATOR
        }
        if (invalidUids.isNotEmpty()) {
            onError("Cannot allocate to inactive members or operators")
            return
        }
        viewModelScope.launch {
            try {
                workspaceRepository.updateProfitShareAllocations(allocations, participantDetails)
                onSuccess()
            } catch (e: Exception) {
                onError(e.message ?: "Failed to update profit share allocations")
            }
        }
    }

    fun updateSettings(updated: AppSettingsEntity, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                val current = settings.value
                val safeSettings = if (!isCollaborationOwner.value) {
                    updated.copy(
                        businessName = current.businessName,
                        businessAddress = current.businessAddress,
                        gstNumber = current.gstNumber,
                        ownerName = current.ownerName,
                        businessPhone = current.businessPhone
                    )
                } else {
                    updated
                }
                workspaceRepository.updateSettings(safeSettings)

                // Propagate updated personal profile name to FirebaseAuth and users collection immediately
                val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                if (user != null) {
                    val uid = user.uid
                    val nameToSet = if (isCollaborationOwner.value) safeSettings.ownerName.trim() else safeSettings.activePartnerName.trim()
                    if (nameToSet.isNotBlank() && nameToSet != user.displayName) {
                        val currentProf = currentUserProfile.value
                        if (currentProf != null) {
                            authRepository.setAuthenticatedProfile(currentProf.copy(displayName = nameToSet))
                        }
                        try {
                            val profileUpdates = com.google.firebase.auth.UserProfileChangeRequest.Builder()
                                .setDisplayName(nameToSet)
                                .build()
                            user.updateProfile(profileUpdates)
                            com.google.firebase.firestore.FirebaseFirestore.getInstance()
                                .collection("users").document(uid)
                                .set(mapOf("displayName" to nameToSet), com.google.firebase.firestore.SetOptions.merge())
                        } catch (e: Exception) {
                            android.util.Log.w("TRAC_FIRESTORE", "Profile update notice: ${e.message}")
                        }
                    }
                }

                onSuccess()
            } catch (e: Exception) {
                android.util.Log.w("TRAC_FIRESTORE", "Cloud update settings failed: ${e.message}")
                _syncMessage.value = "Action failed: ${e.message ?: "please retry"}"
            }
        }
    }

    fun completeInitialSetup(
        displayName: String,
        businessName: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!isCollaborationOwner.value ||
            currentUserRole.value.equals(com.example.data.auth.RoleUtils.ROLE_PARTNER, ignoreCase = true) ||
            currentUserRole.value.equals(com.example.data.auth.RoleUtils.ROLE_OPERATOR, ignoreCase = true)
        ) {
            onError("Only the workspace owner can configure initial business setup.")
            return
        }
        viewModelScope.launch {
            try {
                val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                if (user != null) {
                    val uid = user.uid
                    try {
                        val profileUpdates = com.google.firebase.auth.UserProfileChangeRequest.Builder()
                            .setDisplayName(displayName.trim())
                            .build()
                        user.updateProfile(profileUpdates)
                    } catch (e: Exception) {
                        android.util.Log.w("TRAC_SETUP", "FirebaseAuth updateProfile failed: ${e.message}")
                    }
                    try {
                        com.google.firebase.firestore.FirebaseFirestore.getInstance()
                            .collection("users").document(uid)
                            .set(mapOf("displayName" to displayName.trim(), "businessName" to businessName.trim()), com.google.firebase.firestore.SetOptions.merge())
                    } catch (e: Exception) {
                        android.util.Log.w("TRAC_SETUP", "Firestore user update failed: ${e.message}")
                    }
                }

                // Update Room AppSettings & workspace settings
                val current = settings.value
                val personalWsId = workspaceRepository.getPersonalWorkspaceId() ?: current.workspaceId
                val updated = current.copy(
                    workspaceId = personalWsId,
                    businessName = businessName.trim(),
                    ownerName = displayName.trim(),
                    activePartnerName = displayName.trim()
                )
                workspaceRepository.updateSettings(updated)

                if (personalWsId.isNotBlank()) {
                    try {
                        com.google.firebase.firestore.FirebaseFirestore.getInstance()
                            .collection("workspaces").document(personalWsId)
                            .set(mapOf("name" to businessName.trim(), "updatedAt" to System.currentTimeMillis()), com.google.firebase.firestore.SetOptions.merge())
                    } catch (e: Exception) {
                        android.util.Log.w("TRAC_SETUP", "Firestore workspace name update failed: ${e.message}")
                    }
                }

                onSuccess()
            } catch (e: Exception) {
                android.util.Log.e("TRAC_SETUP", "Initial setup failed: ${e.message}", e)
                onError(e.message ?: "Failed to save profile setup")
            }
        }
    }

    fun pushUnsyncedToCloud(onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val online = isEffectiveOnline.value
            if (!online) {
                _syncMessage.value = "Device is offline. Local SQLite records safe."
                onComplete(false)
                return@launch
            }

            _isSyncing.value = true
            _syncMessage.value = "Pushing local SQLite entries to Cloud..."
            delay(800) // Smooth sync visual feedback

            try {
                val result = workspaceRepository.pushUnsyncedToCloud(isOnline = true)
                _syncMessage.value = result.message
                onComplete(result.isSuccess)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncMessage.value = e.message ?: "Sync unavailable; pending actions are retained"
                onComplete(false)
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun retryRejectedCollection(operationId: String) {
        viewModelScope.launch {
            if (!isEffectiveOnline.value) {
                _syncMessage.value = "Connect to the network before retrying; original action retained"
                return@launch
            }
            _isSyncing.value = true
            try {
                workspaceRepository.retryRejectedCollection(operationId)
                val result = workspaceRepository.pushUnsyncedToCloud(isOnline = true)
                _syncMessage.value = result.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncMessage.value = e.message ?: "Retry unavailable; original action retained"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun updateExtension(extension: com.example.data.entity.WorkTypeExtensionEntity) {
        viewModelScope.launch { try { workspaceRepository.updateExtension(extension) } catch (e: Exception) { _syncMessage.value = e.message ?: "Extension update failed" } }
    }
    fun deleteExtension(extension: com.example.data.entity.WorkTypeExtensionEntity) {
        viewModelScope.launch { try { workspaceRepository.deleteExtension(extension) } catch (e: Exception) { _syncMessage.value = e.message ?: "Extension deletion failed" } }
    }

    fun triggerSync() {
        pushUnsyncedToCloud()
    }

    fun getJobsForCustomer(customerId: Long) = jobs.map { rows -> rows.filter { it.customerId == customerId } }

    // --- Firebase Authentication ---

    fun signInWithGoogle(
        context: Context,
        webClientId: String? = null,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {},
        onNoAccountFound: ((UserProfile) -> Unit)? = null
    ) {
        if (!networkMonitor.isOnline.value) {
            _isSyncing.value = false
            onError("Unable to connect. Check your internet connection and try again.")
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            try {
                kotlinx.coroutines.withTimeout(30000L) {
                    val result = authRepository.signInWithGoogle(context, webClientId)
                    if (result.isSuccess) {
                        val profile = result.getOrThrow()
                        val accountExists = workspaceRepository.checkUserExists(profile.uid)
                        if (!accountExists && onNoAccountFound != null) {
                            _isSyncing.value = false
                            onNoAccountFound(profile)
                        } else {
                            val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                            _isSyncing.value = false
                            initResult.onSuccess {
                                loadAvailableWorkspaces()
                                onSuccess(profile)
                            }.onWorkspaceFailure { e ->
                                onError(e.message ?: "Workspace initialization failed")
                            }
                        }
                    } else {
                        _isSyncing.value = false
                        val e = result.exceptionOrNull()
                        onError(mapFirebaseAuthError(e))
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                _isSyncing.value = false
                onError("Unable to connect. Check your internet connection and try again.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                onError(mapFirebaseAuthError(e))
            }
        }
    }

    fun createAccountForGoogleUser(
        profile: UserProfile,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                // Initialize user with default role = Owner
                val newProfile = profile.copy(displayName = profile.displayName?.ifBlank { null } ?: "Owner")
                val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(newProfile) }
                _isSyncing.value = false
                initResult.onSuccess {
                    loadAvailableWorkspaces()
                    onSuccess(newProfile)
                }.onWorkspaceFailure { e ->
                    onError(e.message ?: "Account creation failed")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                onError(e.message ?: "Account creation failed")
            }
        }
    }

    fun createAccountForPhoneUser(
        fullName: String,
        businessName: String,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        if (user == null || user.isAnonymous || user.phoneNumber.isNullOrBlank()) {
            onError("Please verify your phone number with OTP before creating an account.")
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            try {
                val newProfile = workspaceRepository.createPersonalWorkspace(user, fullName, businessName)

                // Update auth repository state
                authRepository.setAuthenticatedProfile(newProfile)

                // Initialize workspace locally
                val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(newProfile) }
                _isSyncing.value = false
                initResult.onSuccess {
                    loadAvailableWorkspaces()
                    onSuccess(newProfile)
                }.onWorkspaceFailure { e ->
                    onError(e.message ?: "Workspace setup is incomplete. Retry to recover the same workspace.")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                Log.e("TRAC_AUTH", "Failed to create account for phone user: ${e.message}", e)
                onError(e.message ?: "Account registration failed")
            }
        }
    }

    fun signInWithEmail(
        email: String,
        password: String,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {},
        onNoAccountFound: (() -> Unit)? = null
    ) {
        if (!networkMonitor.isOnline.value) {
            _isSyncing.value = false
            onError("Unable to connect. Check your internet connection and try again.")
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            try {
                kotlinx.coroutines.withTimeout(20000L) {
                    val result = authRepository.signInWithEmail(email, password)
                    if (result.isSuccess) {
                        val profile = result.getOrThrow()
                        val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                        _isSyncing.value = false
                        initResult.onSuccess {
                            loadAvailableWorkspaces()
                            onSuccess(profile)
                        }.onWorkspaceFailure { e ->
                            onError(e.message ?: "Workspace initialization failed")
                        }
                    } else {
                        _isSyncing.value = false
                        val e = result.exceptionOrNull()
                        val mapped = mapFirebaseAuthError(e)
                        if (mapped.contains("No account found", ignoreCase = true) && onNoAccountFound != null) {
                            onNoAccountFound()
                        } else {
                            onError(mapped)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                _isSyncing.value = false
                onError("Unable to connect. Check your internet connection and try again.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                onError(mapFirebaseAuthError(e))
            }
        }
    }

    fun signUpWithEmail(
        email: String,
        password: String,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!networkMonitor.isOnline.value) {
            _isSyncing.value = false
            onError("Unable to connect. Check your internet connection and try again.")
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            try {
                kotlinx.coroutines.withTimeout(25000L) {
                    val result = authRepository.signUpWithEmail(email, password)
                    if (result.isSuccess) {
                        val profile = result.getOrThrow()
                        val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                        _isSyncing.value = false
                        initResult.onSuccess {
                            loadAvailableWorkspaces()
                            onSuccess(profile)
                        }.onWorkspaceFailure { e ->
                            onError(e.message ?: "Workspace initialization failed")
                        }
                    } else {
                        _isSyncing.value = false
                        val e = result.exceptionOrNull()
                        onError(mapFirebaseAuthError(e))
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                _isSyncing.value = false
                onError("Unable to connect. Check your internet connection and try again.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                onError(mapFirebaseAuthError(e))
            }
        }
    }

    private fun mapFirebaseAuthError(exception: Throwable?): String {
        if (exception == null) return "Authentication failed. Please try again."
        val errorCode = (exception as? com.google.firebase.auth.FirebaseAuthException)?.errorCode
        val msg = exception.message?.lowercase() ?: ""
        return when {
            isDemoEmulatorRequiredMessage(msg) ->
                com.example.data.firebase.FirebaseAuthService.DEMO_EMULATOR_REQUIRED_MSG
            isFirebaseConfigErrorMessage(msg) ->
                com.example.data.firebase.FirebaseAuthService.FIREBASE_CONFIG_UNAVAILABLE_MSG
            com.example.data.firebase.FirebaseAuthService.isWebVerificationCanceled(errorCode, exception.message) ->
                com.example.data.firebase.FirebaseAuthService.WEB_VERIFICATION_CANCELED_MSG
            com.example.data.firebase.FirebaseAuthService.isAppVerificationError(errorCode, exception.message) ->
                com.example.data.firebase.FirebaseAuthService.APP_VERIFICATION_FAILED_MSG
            msg.contains("too_short") || msg.contains("format of the phone number") || msg.contains("invalid-phone-number") || msg.contains("e.164") ->
                "Invalid phone number format. Please enter a valid 10-digit mobile number."
            exception is com.google.firebase.auth.FirebaseAuthInvalidUserException || msg.contains("user-not-found") ->
                "No account found with this email. Please check your email or sign up."
            exception is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException || msg.contains("wrong-password") || msg.contains("invalid-credential") || msg.contains("invalid-password") ->
                "Incorrect email or password. Please try again."
            exception is com.google.firebase.auth.FirebaseAuthUserCollisionException || msg.contains("email-already-in-use") || msg.contains("email-already-exists") ->
                "An account with this email already exists. Please sign in instead."
            exception is com.google.firebase.auth.FirebaseAuthWeakPasswordException || msg.contains("weak-password") ->
                "Password is too weak. Please use at least 6 characters."
            exception is com.google.firebase.FirebaseNetworkException || msg.contains("network") || msg.contains("unable to resolve host") ->
                "Unable to connect. Check your internet connection and try again."
            msg.contains("too-many-requests") ->
                "Too many failed attempts. Please wait a moment and try again."
            msg.contains("invalid-email") ->
                "Invalid email format. Please enter a valid email address."
            else -> exception.localizedMessage ?: "Authentication failed. Please try again."
        }
    }

    suspend fun checkPhoneAccount(phone: String): AccountLookupResult {
        val digits = phone.filter { it.isDigit() }
        if (digits.length < 10) {
            Log.w("TRAC_AUTH", "[AUTH] INVALID_PHONE digits=${digits.length} -> NAVIGATION_BLOCKED")
            return AccountLookupResult.Error("Invalid phone number. Please enter a valid 10-digit mobile number.")
        }


        if (!networkMonitor.isOnline.value) {
            Log.w("TRAC_AUTH", "[AUTH] OFFLINE_LOOKUP_BLOCKED phone=$digits -> NAVIGATION_BLOCKED")
            return AccountLookupResult.Error("Unable to connect. Check your internet connection and try again.", isNetworkError = true)
        }

        Log.i("TRAC_AUTH", "[AUTH] CHECKING_PHONE_ACCOUNT phone=$digits")
        val result = try {
            kotlinx.coroutines.withTimeout(7000L) {
                workspaceRepository.checkPhoneAccountExists(phone)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            AccountLookupResult.Error("Unable to connect. Check your internet connection and try again.", isNetworkError = true)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
            val msg = e.message ?: ""
            if (e is com.google.firebase.FirebaseNetworkException || msg.contains("network", ignoreCase = true)) {
                AccountLookupResult.Error("Unable to connect. Check your internet connection and try again.", isNetworkError = true)
            } else {
                AccountLookupResult.Error(msg.ifBlank { "Account lookup failed" })
            }
        }

        when (result) {
            is AccountLookupResult.Found -> Log.i("TRAC_AUTH", "[AUTH] ACCOUNT_FOUND phone=$digits uid=${result.uid}")
            is AccountLookupResult.NotFound -> Log.i("TRAC_AUTH", "[AUTH] ACCOUNT_NOT_FOUND phone=$digits -> NAVIGATION_BLOCKED")
            is AccountLookupResult.Error -> Log.w("TRAC_AUTH", "[AUTH] ACCOUNT_LOOKUP_ERROR phone=$digits error=${result.message} -> NAVIGATION_BLOCKED")
        }
        return result
    }

    fun sendPhoneOtp(
        activity: Activity,
        phone: String,
        onCodeSent: () -> Unit = {},
        onError: (String) -> Unit = {},
        onAutoVerified: (UserProfile) -> Unit = {}
    ) {
        if (!networkMonitor.isOnline.value) {
            _isSyncing.value = false
            onError("Unable to connect. Check your internet connection and try again.")
            return
        }

        _isSyncing.value = true
        var isFinished = false

        // 65-second watchdog timer aligned with PhoneAuthOptions 60s timeout + browser reCAPTCHA fallback
        val timeoutJob = viewModelScope.launch {
            delay(65000L)
            if (!isFinished) {
                isFinished = true
                _isSyncing.value = false
                authRepository.signOut()
                onError("Unable to send OTP. Please check your connection and try again.")
            }
        }

        authRepository.sendPhoneOtp(
            activity = activity,
            phoneNumber = phone,
            onCodeSent = { verificationId ->
                if (!isFinished) {
                    isFinished = true
                    timeoutJob.cancel()
                    _phoneVerificationId.value = verificationId
                    _isSyncing.value = false
                    onCodeSent()
                }
            },
            onError = { msg ->
                if (!isFinished) {
                    isFinished = true
                    timeoutJob.cancel()
                    _isSyncing.value = false
                    val userMsg = when {
                        isDemoEmulatorRequiredMessage(msg) ->
                            com.example.data.firebase.FirebaseAuthService.DEMO_EMULATOR_REQUIRED_MSG
                        isFirebaseConfigErrorMessage(msg) ->
                            com.example.data.firebase.FirebaseAuthService.FIREBASE_CONFIG_UNAVAILABLE_MSG
                        com.example.data.firebase.FirebaseAuthService.isWebVerificationCanceled(null, msg) ->
                            com.example.data.firebase.FirebaseAuthService.WEB_VERIFICATION_CANCELED_MSG
                        com.example.data.firebase.FirebaseAuthService.isAppVerificationError(null, msg) ->
                            com.example.data.firebase.FirebaseAuthService.APP_VERIFICATION_FAILED_MSG
                        msg.contains("network", ignoreCase = true) || msg.contains("unavailable", ignoreCase = true) ->
                            "Unable to connect. Check your internet connection and try again."
                        else -> msg
                    }
                    onError(userMsg)
                }
            },
            onAutoVerified = { profile ->
                if (!isFinished) {
                    isFinished = true
                    timeoutJob.cancel()
                    viewModelScope.launch {
                        val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                        _isSyncing.value = false
                        initResult.onSuccess {
                            loadAvailableWorkspaces()
                            onAutoVerified(profile)
                        }.onWorkspaceFailure { e ->
                            onError(e.message ?: "Workspace initialization failed")
                        }
                    }
                }
            }
        )
    }

    fun verifyPhoneOtp(
        otpCode: String,
        onSuccess: (UserProfile) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val verificationId = _phoneVerificationId.value
        if (verificationId == null) {
            onError("Verification ID missing. Please request a new OTP.")
            return
        }

        viewModelScope.launch {
            _isSyncing.value = true
            try {
                kotlinx.coroutines.withTimeout(20000L) {
                    val result = authRepository.verifyPhoneOtp(verificationId, otpCode)
                    if (result.isSuccess) {
                        val profile = result.getOrThrow()
                        val initResult = awaitWorkspaceRequest { workspaceRepository.initializeForUser(profile) }
                        _isSyncing.value = false
                        initResult.onSuccess {
                            loadAvailableWorkspaces()
                            onSuccess(profile)
                        }.onWorkspaceFailure { e ->
                            onError(e.message ?: "Workspace initialization failed")
                        }
                    } else {
                        _isSyncing.value = false
                        val e = result.exceptionOrNull()
                        val rawMsg = e?.message ?: "Invalid OTP Code"
                        val userMsg = when {
                            isDemoEmulatorRequiredMessage(rawMsg) ->
                                com.example.data.firebase.FirebaseAuthService.DEMO_EMULATOR_REQUIRED_MSG
                            isFirebaseConfigErrorMessage(rawMsg) ->
                                com.example.data.firebase.FirebaseAuthService.FIREBASE_CONFIG_UNAVAILABLE_MSG
                            rawMsg.contains("No account found", ignoreCase = true) || rawMsg.contains("Account not registered", ignoreCase = true) ->
                                "No account found"
                            rawMsg.contains("session-expired", ignoreCase = true) || rawMsg.contains("expired", ignoreCase = true) ->
                                "OTP has expired. Please request a new OTP."
                            rawMsg.contains("invalid", ignoreCase = true) || rawMsg.contains("format", ignoreCase = true) || rawMsg.contains("code", ignoreCase = true) ->
                                "Invalid OTP code. Please enter the correct 6-digit OTP."
                            rawMsg.contains("network", ignoreCase = true) || rawMsg.contains("timeout", ignoreCase = true) ->
                                "Unable to connect. Check your internet connection and try again."
                            else -> rawMsg
                        }
                        onError(userMsg)
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                _isSyncing.value = false
                onError("Unable to connect. Check your internet connection and try again.")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _isSyncing.value = false
                throw cancelled
            } catch (e: Exception) {
                _isSyncing.value = false
                onError(e.message ?: "OTP verification failed")
            }
        }
    }

    fun logout(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                com.example.data.firebase.OwnerActivityPush.unregister(getApplication<Application>())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                Log.w("TRAC_OWNER_PUSH", "Owner activity registration cleanup unavailable")
            }
            try {
                authRepository.signOut()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            workspaceRepository.stopWorkspaceListeners()
            printJobCoordinator.onSessionCleared()
            printerManager.onSessionCleared()
            _newEntryDraft.value = null
            draftActorUid = null
            // Authentication is per account; never write shared workspace settings after sign-out.
            onComplete()
        }
    }

    override fun onCleared() {
        printJobCoordinator.onSessionCleared()
        printerManager.onSessionCleared()
        super.onCleared()
    }

    private fun isDemoEmulatorRequiredMessage(rawMessage: String): Boolean {
        val lower = rawMessage.lowercase()
        return lower.contains("demo-aidhunt-v16") ||
            lower.contains("local firebase emulator") ||
            lower.contains("api key not valid")
    }

    private fun isFirebaseConfigErrorMessage(rawMessage: String): Boolean {
        val lower = rawMessage.lowercase()
        return lower.contains("not initialized") ||
            lower.contains("not configured") ||
            lower.contains("configuration unavailable") ||
            lower.contains("google-services") ||
            lower.contains("firebaseapp")
    }
}
