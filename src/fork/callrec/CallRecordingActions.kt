package desu.inugram.callrec

import android.widget.Toast
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import java.io.File

object CallRecordingActions {
    // entiny: Telegram refuses to upload from the private data dir, so a copy in the sharing cache is sent
    fun sendToSavedMessages(source: File, mime: String, callAccount: Int = UserConfig.selectedAccount) {
        if (callAccount !in 0 until UserConfig.MAX_ACCOUNT_COUNT || !UserConfig.getInstance(callAccount).isClientActivated) {
            Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(R.string.InuCallRecSaveFailed), Toast.LENGTH_SHORT).show()
            return
        }
        val account = callAccount
        val self = UserConfig.getInstance(account).getClientUserId()
        Utilities.globalQueue.postRunnable {
            val copy = try {
                val dir = AndroidUtilities.getSharingDirectory()
                dir.mkdirs()
                source.copyTo(File(dir, source.name), overwrite = true)
            } catch (e: Exception) {
                FileLog.e(e)
                null
            }
            AndroidUtilities.runOnUIThread {
                if (copy == null) {
                    Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(R.string.InuCallRecSaveFailed), Toast.LENGTH_SHORT).show()
                    return@runOnUIThread
                }
                if (UserConfig.getInstance(account).getClientUserId() != self || self == 0L) {
                    copy.delete()
                    return@runOnUIThread
                }
                SendMessagesHelper.prepareSendingDocument(
                    AccountInstance.getInstance(account), copy.absolutePath, copy.absolutePath, null, null, mime, self,
                    null, null, null, null, null, true, 0, null, null, false
                )
                Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(R.string.InuCallRecSentToSaved), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
