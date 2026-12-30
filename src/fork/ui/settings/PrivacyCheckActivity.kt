package desu.inugram.ui.settings

import android.view.View
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.security.PrivacyCheckHelper
import desu.inugram.helpers.security.PrivacyCheckHelper.AsyncState
import desu.inugram.helpers.security.PrivacyCheckHelper.RowState
import desu.inugram.helpers.security.PrivacyCheckHelper.Status
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Components.AlertsCreator
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.UniversalRecyclerView
import org.telegram.ui.PrivacyControlActivity
import org.telegram.ui.PrivacySettingsActivity
import org.telegram.ui.SessionsActivity
import org.telegram.ui.TwoStepVerificationActivity
import org.telegram.ui.TwoStepVerificationSetupActivity

class PrivacyCheckActivity : SettingsPageActivity(), NotificationCenter.NotificationCenterDelegate {
    private var observedAccount = -1
    private var destroyed = false
    private var generation = 0

    private var passwordState: AsyncState<TLGen_account_Password> = AsyncState.Loading
    private var otherSessionsState: AsyncState<Int> = AsyncState.Loading
    private var webSessionsState: AsyncState<Int> = AsyncState.Loading

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuPrivacyCheck)

    override fun onFragmentCreate(): Boolean {
        if (!super.onFragmentCreate()) return false
        observedAccount = currentAccount
        val nc = NotificationCenter.getInstance(observedAccount)
        nc.addObserver(this, NotificationCenter.privacyRulesUpdated)
        nc.addObserver(this, NotificationCenter.twoStepPasswordChanged)
        nc.addObserver(this, NotificationCenter.didSetOrRemoveTwoStepPassword)
        return true
    }

    override fun onFragmentDestroy() {
        destroyed = true
        if (observedAccount >= 0) {
            val nc = NotificationCenter.getInstance(observedAccount)
            nc.removeObserver(this, NotificationCenter.privacyRulesUpdated)
            nc.removeObserver(this, NotificationCenter.twoStepPasswordChanged)
            nc.removeObserver(this, NotificationCenter.didSetOrRemoveTwoStepPassword)
            ConnectionsManager.getInstance(observedAccount).cancelRequestsForGuid(classGuid)
        }
        super.onFragmentDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshChecks()
    }

    // entiny: PrivacySettingsActivity persists syncContacts in onFragmentDestroy after the back transition
    override fun onTransitionAnimationEnd(isOpen: Boolean, backward: Boolean) {
        super.onTransitionAnimationEnd(isOpen, backward)
        if (isOpen && backward && !destroyed) {
            listView?.adapter?.update(true)
        }
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (destroyed || account != currentAccount) return
        if (id == NotificationCenter.twoStepPasswordChanged || id == NotificationCenter.didSetOrRemoveTwoStepPassword) {
            loadPassword(account, generation)
        }
        listView?.adapter?.update(true)
    }

    private fun refreshChecks() {
        val account = currentAccount
        val gen = ++generation
        if (!UserConfig.getInstance(account).isClientActivated) {
            passwordState = AsyncState.Error
            otherSessionsState = AsyncState.Error
            webSessionsState = AsyncState.Error
            listView?.adapter?.update(true)
            return
        }
        passwordState = AsyncState.Loading
        otherSessionsState = AsyncState.Loading
        webSessionsState = AsyncState.Loading
        listView?.adapter?.update(true)

        ContactsController.getInstance(account).loadPrivacySettings(true)
        loadPassword(account, gen)
        loadAuthorizations(account, gen)
        loadWebAuthorizations(account, gen)
    }

    private fun loadPassword(account: Int, gen: Int) {
        val req = TLMethod_account_getPassword()
        val cm = ConnectionsManager.getInstance(account)
        val reqId = cm.sendRequest(
            req,
            { response, error ->
                AndroidUtilities.runOnUIThread {
                    if (destroyed || gen != generation || account != currentAccount) return@runOnUIThread
                    passwordState = if (error == null && response is TLGen_account_Password) {
                        TwoStepVerificationActivity.initPasswordNewAlgo(response)
                        AsyncState.Loaded(response)
                    } else {
                        AsyncState.Error
                    }
                    listView?.adapter?.update(true)
                }
            },
            ConnectionsManager.RequestFlagFailOnServerErrors or ConnectionsManager.RequestFlagWithoutLogin,
        )
        cm.bindRequestToGuid(reqId, classGuid)
    }

    private fun loadAuthorizations(account: Int, gen: Int) {
        val req = TLMethod_account_getAuthorizations()
        val cm = ConnectionsManager.getInstance(account)
        val reqId = cm.sendRequest(req) { response, error ->
            AndroidUtilities.runOnUIThread {
                if (destroyed || gen != generation || account != currentAccount) return@runOnUIThread
                otherSessionsState = if (error == null && response is TLGen_account_Authorizations) {
                    AsyncState.Loaded(PrivacyCheckHelper.countOtherSessions(response))
                } else {
                    AsyncState.Error
                }
                listView?.adapter?.update(true)
            }
        }
        cm.bindRequestToGuid(reqId, classGuid)
    }

    private fun loadWebAuthorizations(account: Int, gen: Int) {
        val req = TLMethod_account_getWebAuthorizations()
        val cm = ConnectionsManager.getInstance(account)
        val reqId = cm.sendRequest(req) { response, error ->
            AndroidUtilities.runOnUIThread {
                if (destroyed || gen != generation || account != currentAccount) return@runOnUIThread
                webSessionsState = if (error == null && response is TLGen_account_WebAuthorizations) {
                    AsyncState.Loaded(response.authorizations.size)
                } else {
                    AsyncState.Error
                }
                listView?.adapter?.update(true)
            }
        }
        cm.bindRequestToGuid(reqId, classGuid)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val account = currentAccount
        items.add(UItem.asHeader(LocaleController.getString(R.string.PrivacyTitle)))
        items.add(checkRow(ROW_PHONE, R.string.PrivacyPhone, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_PHONE)))
        items.add(checkRow(ROW_ADDED_BY_PHONE, R.string.InuPrivacyCheckFindByPhone, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_ADDED_BY_PHONE)))
        items.add(checkRow(ROW_PHOTO, R.string.PrivacyProfilePhoto, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_PHOTO)))
        items.add(checkRow(ROW_FORWARDS, R.string.PrivacyForwards, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_FORWARDS)))
        items.add(checkRow(ROW_CALLS, R.string.Calls, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_CALLS)))
        items.add(checkRow(ROW_P2P, R.string.PrivacyP2P, PrivacyCheckHelper.evaluatePrivacyRule(account, ContactsController.PRIVACY_RULES_TYPE_P2P)))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.SecurityTitle)))
        items.add(checkRow(ROW_TWO_STEP, R.string.TwoStepVerification, PrivacyCheckHelper.evaluatePassword(passwordState)))
        items.add(checkRow(ROW_SESSIONS, R.string.SessionsTitle, PrivacyCheckHelper.evaluateSessions(otherSessionsState)))
        items.add(checkRow(ROW_WEB_SESSIONS, R.string.WebSessionsTitle, PrivacyCheckHelper.evaluateWebSessions(webSessionsState)))
        items.add(checkRow(ROW_CONTACT_SYNC, R.string.SyncContacts, PrivacyCheckHelper.evaluateContactSync(account)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuPrivacyCheckInfo)))
    }

    private fun checkRow(id: Int, titleRes: Int, state: RowState): UItem {
        val (statusLabel, colorKey) = when (state.status) {
            Status.OK -> LocaleController.getString(R.string.InuPrivacyCheckStatusOk) to Theme.key_windowBackgroundWhiteGreenText
            Status.REVIEW -> LocaleController.getString(R.string.InuPrivacyCheckStatusReview) to Theme.key_text_RedRegular
            Status.UNKNOWN -> LocaleController.getString(R.string.InuPrivacyCheckStatusUnknown) to Theme.key_windowBackgroundWhiteGrayText
        }
        return UItem.ofFactory(StatusCellFactory::class.java).apply {
            this.id = id
            this.text = LocaleController.getString(titleRes)
            this.textValue = statusLabel
            this.subtext = state.detail
            this.object2 = state.status.name
            this.intValue = colorKey
            this.flags = ButtonCellFactory.FLAG_MULTILINE or ButtonCellFactory.FLAG_WRAP_TITLE
        }
    }

    // entiny: the colour is applied in bindView, a rebind without onBind would leave the default value colour
    class StatusCellFactory : ButtonCellFactory() {
        override fun bindView(view: View, item: UItem, divider: Boolean, adapter: UniversalAdapter?, listView: UniversalRecyclerView?) {
            super.bindView(view, item, divider, adapter, listView)
            (view as SettingButtonCell).valueColorKey = item.intValue
            view.updateColors()
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_PHONE,
            ROW_ADDED_BY_PHONE -> presentFragment(PrivacyControlActivity(ContactsController.PRIVACY_RULES_TYPE_PHONE))
            ROW_PHOTO -> presentFragment(PrivacyControlActivity(ContactsController.PRIVACY_RULES_TYPE_PHOTO))
            ROW_FORWARDS -> presentFragment(PrivacyControlActivity(ContactsController.PRIVACY_RULES_TYPE_FORWARDS))
            ROW_CALLS -> presentFragment(PrivacyControlActivity(ContactsController.PRIVACY_RULES_TYPE_CALLS))
            ROW_P2P -> presentFragment(PrivacyControlActivity(ContactsController.PRIVACY_RULES_TYPE_P2P))
            ROW_TWO_STEP -> openTwoStepVerification()
            ROW_SESSIONS -> presentFragment(SessionsActivity(SessionsActivity.TYPE_DEVICES))
            ROW_WEB_SESSIONS -> presentFragment(SessionsActivity(SessionsActivity.TYPE_WEB_SESSIONS))
            ROW_CONTACT_SYNC -> presentFragment(PrivacySettingsActivity())
        }
    }

    private fun openTwoStepVerification() {
        val pwd = (passwordState as? AsyncState.Loaded)?.value
        if (pwd == null) {
            presentFragment(TwoStepVerificationActivity(currentAccount))
            return
        }
        if (!TwoStepVerificationActivity.canHandleCurrentPassword(pwd, false)) {
            AlertsCreator.showUpdateAppAlert(parentActivity, LocaleController.getString(R.string.UpdateAppAlert), true)
            return
        }
        if (pwd.has_password) {
            val fragment = TwoStepVerificationActivity(currentAccount)
            fragment.setPassword(pwd)
            presentFragment(fragment)
        } else {
            val type = if (pwd.email_unconfirmed_pattern.isNullOrEmpty()) {
                TwoStepVerificationSetupActivity.TYPE_INTRO
            } else {
                TwoStepVerificationSetupActivity.TYPE_EMAIL_CONFIRM
            }
            presentFragment(TwoStepVerificationSetupActivity(currentAccount, type, pwd))
        }
    }

    companion object {
        init {
            UItem.UItemFactory.setup(StatusCellFactory())
        }

        private val ROW_PHONE = InuUtils.generateId()
        private val ROW_ADDED_BY_PHONE = InuUtils.generateId()
        private val ROW_PHOTO = InuUtils.generateId()
        private val ROW_FORWARDS = InuUtils.generateId()
        private val ROW_CALLS = InuUtils.generateId()
        private val ROW_P2P = InuUtils.generateId()
        private val ROW_TWO_STEP = InuUtils.generateId()
        private val ROW_SESSIONS = InuUtils.generateId()
        private val ROW_WEB_SESSIONS = InuUtils.generateId()
        private val ROW_CONTACT_SYNC = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "privacy-check",
            titleRes = R.string.InuPrivacyCheck,
            iconRes = R.drawable.entiny_shield_check,
            factory = ::PrivacyCheckActivity,
            autoCollect = false,
            parentTitleRes = R.string.InuPrivacyAnonymity,
        )
    }
}
