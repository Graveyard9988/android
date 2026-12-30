package desu.inugram.helpers.security

import org.telegram.messenger.AccountInstance
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tlgen.*
import org.telegram.ui.PrivacySettingsActivity

object PrivacyCheckHelper {
    enum class Status { OK, REVIEW, UNKNOWN }

    sealed class AsyncState<out T> {
        object Loading : AsyncState<Nothing>()
        object Error : AsyncState<Nothing>()
        data class Loaded<T>(val value: T) : AsyncState<T>()
    }

    data class RowState(val status: Status, val detail: String?)

    private enum class Level { EVERYBODY, CONTACTS, NOBODY }

    fun evaluatePrivacyRule(account: Int, type: Int): RowState {
        val contacts = ContactsController.getInstance(account)
        if (contacts.getLoadingPrivacyInfo(type)) return RowState(Status.UNKNOWN, null)
        val rules = contacts.getPrivacyRules(type) ?: return RowState(Status.UNKNOWN, null)
        val level = classifyLevel(type, rules)
        val ok = when (type) {
            ContactsController.PRIVACY_RULES_TYPE_PHONE,
            ContactsController.PRIVACY_RULES_TYPE_P2P -> level == Level.NOBODY
            else -> level != Level.EVERYBODY
        }
        val detail = formatRule(account, type, rules, level)
        return RowState(if (ok) Status.OK else Status.REVIEW, detail)
    }

    private fun classifyLevel(type: Int, rules: ArrayList<TLGen_PrivacyRule>): Level {
        var hasDisallowTarget = false
        var hasAllowTarget = false
        for (rule in rules) {
            when (rule) {
                is TLGen_PrivacyRule_privacyValueAllowAll -> return Level.EVERYBODY
                is TLGen_PrivacyRule_privacyValueAllowContacts -> return Level.CONTACTS
                is TLGen_PrivacyRule_privacyValueDisallowAll -> return Level.NOBODY
                is TLGen_PrivacyRule_privacyValueDisallowUsers,
                is TLGen_PrivacyRule_privacyValueDisallowChatParticipants -> hasDisallowTarget = true
                is TLGen_PrivacyRule_privacyValueAllowUsers,
                is TLGen_PrivacyRule_privacyValueAllowChatParticipants -> hasAllowTarget = true
            }
        }
        if (type == ContactsController.PRIVACY_RULES_TYPE_ADDED_BY_PHONE) return Level.EVERYBODY
        return if (hasDisallowTarget && !hasAllowTarget) Level.EVERYBODY else Level.NOBODY
    }

    private fun formatRule(account: Int, type: Int, rules: ArrayList<TLGen_PrivacyRule>, level: Level): String {
        if (type == ContactsController.PRIVACY_RULES_TYPE_ADDED_BY_PHONE && rules.isEmpty()) {
            return LocaleController.getString(
                when (level) {
                    Level.EVERYBODY -> R.string.LastSeenEverybody
                    Level.CONTACTS -> R.string.LastSeenContacts
                    Level.NOBODY -> R.string.LastSeenNobody
                }
            )
        }
        return PrivacySettingsActivity.formatRulesString(AccountInstance.getInstance(account), type)
    }

    fun evaluatePassword(state: AsyncState<TLGen_account_Password>): RowState = when (state) {
        is AsyncState.Loaded -> if (state.value.has_password) {
            RowState(Status.OK, LocaleController.getString(R.string.PasswordOn))
        } else {
            RowState(Status.REVIEW, LocaleController.getString(R.string.PasswordOff))
        }
        else -> RowState(Status.UNKNOWN, null)
    }

    fun countOtherSessions(res: TLGen_account_Authorizations): Int =
        res.authorizations.count { !it.current && (it.flags and 1) == 0 }

    fun evaluateSessions(state: AsyncState<Int>): RowState = when (state) {
        is AsyncState.Loaded -> if (state.value == 0) {
            RowState(Status.OK, LocaleController.getString(R.string.InuPrivacyCheckOnlyThisDevice))
        } else {
            RowState(Status.REVIEW, LocaleController.formatPluralString("InuPrivacyCheckOtherSessions", state.value))
        }
        else -> RowState(Status.UNKNOWN, null)
    }

    fun evaluateWebSessions(state: AsyncState<Int>): RowState = when (state) {
        is AsyncState.Loaded -> if (state.value == 0) {
            RowState(Status.OK, LocaleController.getString(R.string.InuPrivacyCheckNone))
        } else {
            RowState(Status.REVIEW, LocaleController.formatPluralString("InuPrivacyCheckWebSites", state.value))
        }
        else -> RowState(Status.UNKNOWN, null)
    }

    fun evaluateContactSync(account: Int): RowState =
        if (UserConfig.getInstance(account).syncContacts) {
            RowState(Status.REVIEW, LocaleController.getString(R.string.PasswordOn))
        } else {
            RowState(Status.OK, LocaleController.getString(R.string.PasswordOff))
        }
}
