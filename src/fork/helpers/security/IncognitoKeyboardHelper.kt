package desu.inugram.helpers.security

import android.view.inputmethod.EditorInfo
import androidx.core.view.inputmethod.EditorInfoCompat
import desu.inugram.InuConfig

object IncognitoKeyboardHelper {
    @JvmStatic
    fun apply(outAttrs: EditorInfo?) {
        if (!InuConfig.INCOGNITO_KEYBOARD.value || outAttrs == null) return
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
}
