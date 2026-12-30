package desu.inugram.helpers.profile

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.content.DialogInterface
import android.os.Bundle
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.collection.LongSparseArray
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import desu.inugram.InuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionKey
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginIcons
// #endif
import desu.inugram.helpers.WebAppHelper
import desu.inugram.helpers.restrictions.OpenUnavailableHelper
import desu.inugram.helpers.archive.ArchiveExclusionHelper
import desu.inugram.helpers.archive.ArchiveScope
import desu.inugram.helpers.chat.BlockedMessagesHelper
import desu.inugram.helpers.chat.ChatExportHelper
import desu.inugram.helpers.chat.ChatHelper
import desu.inugram.helpers.chat.ForumDisplayHelper
import desu.inugram.helpers.chat.SelfMessageWipeHelper
import desu.inugram.helpers.security.GhostHelper
import desu.inugram.ui.profile.DeleteProfilePhotosSheet
import java.util.WeakHashMap
import org.json.JSONArray
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.support.LongSparseLongArray
import org.telegram.messenger.time.FastDateFormat
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextDetailCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.ProfileGalleryBlurView
import org.telegram.ui.Components.ProfileGalleryView
import org.telegram.ui.ProfileActivity
import org.telegram.ui.Stars.StarsController
import org.telegram.ui.Stories.StoriesController
import org.telegram.ui.LaunchActivity
import java.util.Date

object ProfileHelper {
    const val ACTION_TOGGLE_HIDE_WALLPAPER = 505
    const val ACTION_TOGGLE_HIDE_THEME = 506
    const val ACTION_TOGGLE_HIDE_MESSAGES = 507
    const val ACTION_TOGGLE_GHOST_DIALOG = 508
    const val ACTION_MARK_AS_READ = 509
    const val ACTION_DELETE_PROFILE_PHOTOS = 510
    const val ACTION_TOGGLE_PRESENCE_WATCH = 511
    const val ACTION_DELETE_MY_MESSAGES = 512
    const val ACTION_EXPORT_CHAT = 513
    const val ACTION_EDIT_LOCAL_NAME = 514
    const val ACTION_SHOW_CONTACT_CHANGES = 515
    const val ACTION_DELETE_EXCLUSION = 516
    const val ACTION_EDIT_EXCLUSION = 517
    const val ACTION_TOGGLE_LOCAL_PHOTO = 518
    const val ACTION_DEBUG_CLEAR_CACHE = 599

    private const val GRADIENT_FADE_DARK = 0x80000000.toInt()
    private val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val actionsBackdropPaint = Paint()
    private var cachedRampGradient: LinearGradient? = null
    private var cachedRampHeight = 0f

    @JvmStatic
    fun useProfilePhotoGradientFade(): Boolean = InuConfig.PROFILE_PHOTO_GRADIENT_FADE.value

    @JvmStatic
    fun reduceMotion(): Boolean = InuConfig.REDUCE_PROFILE_MOTION.value

    @JvmStatic
    fun preferMediaTab(): Boolean = InuConfig.PROFILE_PREFER_MEDIA_TAB.value

    @JvmStatic
    fun useMaterialProfileActions(): Boolean = InuConfig.MATERIAL_PROFILE_ACTIONS.value

    @JvmStatic
    fun applyMaterialActionsLayout(row: LinearLayout, width: Int) {
        if (!useMaterialProfileActions()) return
        var count = 0
        for (i in 0 until row.childCount) if (row.getChildAt(i).visibility != View.GONE) count++
        val gap = AndroidUtilities.dp(7f)
        val slots = maxOf(4, count)
        val actionWidth = minOf((width - gap * (slots - 1)) / slots, AndroidUtilities.dp(112f))
        for (i in 0 until row.childCount) {
            val action = row.getChildAt(i)
            if (action.visibility == View.GONE) continue
            val lp = action.layoutParams as LinearLayout.LayoutParams
            lp.width = actionWidth
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
            lp.weight = 0f
            lp.rightMargin = if (--count == 0) 0 else gap
        }
    }

    @JvmStatic
    fun applyReduceMotionAlpha(openAnimationInProgress: Boolean, diff: Float, vararg views: View?) {
        if (!reduceMotion() || openAnimationInProgress) return
        val fade = diff.coerceIn(0f, 1f)
        for (v in views) v?.alpha = fade
    }

    @JvmStatic
    fun notifyBlurExpandProgress(pager: ProfileGalleryView?, value: Float) {
        val b = pager?.blurDrawer ?: return
        b.inu_expandProgress = value
        b.invalidate()
    }

    @JvmStatic
    fun effectiveChipExpand(
        playProfileAnimation: Int,
        avatarAnimationProgress: Float,
        currentExpandAnimatorValue: Float,
        openAnimationInProgress: Boolean
    ): Float = when {
        playProfileAnimation == 2 -> 1f
        // entiny: stock reuses currentExpandAnimatorValue during open animation which causes 8dp jump on last frame
        openAnimationInProgress -> 0f
        avatarAnimationProgress >= 1f || playProfileAnimation == 0 -> currentExpandAnimatorValue.coerceIn(0f, 1f)
        else -> 0f
    }

    @JvmStatic
    fun expandedActionsOffset(
        playProfileAnimation: Int,
        avatarAnimationProgress: Float,
        currentExpandAnimatorValue: Float,
        openAnimationInProgress: Boolean
    ): Float {
        if (!useProfilePhotoGradientFade()) return 0f
        return AndroidUtilities.dpf2(8f) * effectiveChipExpand(
            playProfileAnimation,
            avatarAnimationProgress,
            currentExpandAnimatorValue,
            openAnimationInProgress
        )
    }

    @JvmStatic
    fun adjustChipColor(btnColor: Int, whiteColor: Int, expandProgress: Float): Int =
        if (useProfilePhotoGradientFade() && expandProgress > 0f) {
            ColorUtils.blendARGB(btnColor, whiteColor, expandProgress)
        } else btnColor

    @JvmStatic
    fun drawProfilePhotoGradientFade(
        canvas: Canvas,
        blurView: ProfileGalleryBlurView,
        width: Float,
        translate: Boolean,
        fraction: Float,
        alpha: Float,
    ): Boolean {
        if (!useProfilePhotoGradientFade()) return false
        val visibility = (1f - fraction).coerceIn(0f, 1f) * alpha.coerceIn(0f, 1f)
        if (visibility <= 0f || width <= 0f) return true

        val openingScale = if (blurView.measuredWidth > 0) width / blurView.measuredWidth else 1f
        val sizePx = blurView.size * openingScale
        val actionPx = blurView.actionSize * openingScale
        val scaledSize = sizePx * (1f - fraction).coerceIn(0f, 1f)

        val photoTop = if (translate) -scaledSize else 0f
        val photoBottom = if (translate) 0f else sizePx
        val actionBottom = if (translate) 0f else sizePx + actionPx

        if (photoBottom > photoTop) {
            val rampEnd = AndroidUtilities.dpf2(56f).coerceAtMost(photoBottom - photoTop)
            fadePaint.shader = getRampGradient(rampEnd)
            fadePaint.alpha = (visibility * 255f).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(0f, photoTop)
            canvas.drawRect(0f, 0f, width, rampEnd, fadePaint)
            canvas.restore()
            fadePaint.shader = null

            if (photoTop + rampEnd < photoBottom) {
                fadePaint.color = GRADIENT_FADE_DARK
                fadePaint.alpha = ((GRADIENT_FADE_DARK ushr 24) * visibility).toInt().coerceIn(0, 255)
                canvas.drawRect(0f, photoTop + rampEnd, width, photoBottom, fadePaint)
            }
        }

        if (actionBottom > photoBottom) {
            actionsBackdropPaint.color = Theme.getColor(Theme.key_windowBackgroundGray)
            actionsBackdropPaint.alpha = (visibility * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, photoBottom, width, actionBottom, actionsBackdropPaint)
        }

        return true
    }

    private fun getRampGradient(rampHeight: Float): LinearGradient {
        cachedRampGradient?.let { if (cachedRampHeight == rampHeight) return it }
        return LinearGradient(
            0f, 0f, 0f, rampHeight,
            Color.TRANSPARENT, GRADIENT_FADE_DARK,
            Shader.TileMode.CLAMP,
        ).also {
            cachedRampGradient = it
            cachedRampHeight = rampHeight
        }
    }

    @JvmStatic
    fun shouldShowIdRow(): Boolean {
        return InuConfig.PROFILE_ID_MODE.value != InuConfig.ProfileIdModeItem.OFF
    }

    private fun getRawDialogWallpaper(currentAccount: Int, dialogId: Long): org.telegram.tlgen.TLGen_WallPaper? {
        val controller = MessagesController.getInstance(currentAccount)
        return if (dialogId >= 0) controller.getUserFull(dialogId)?.wallpaper
        else controller.getChatFull(-dialogId)?.wallpaper
    }

    @Suppress("DEPRECATION")
    private fun hasRawDialogTheme(currentAccount: Int, dialogId: Long): Boolean {
        val controller = MessagesController.getInstance(currentAccount)
        val emoticon = if (dialogId >= 0) controller.getUserFull(dialogId)?.theme_emoticon
        else controller.getChatFull(-dialogId)?.theme_emoticon
        return !emoticon.isNullOrEmpty()
    }

    @JvmStatic
    fun addMenuItems(fragment: BaseFragment, otherItem: ActionBarMenuItem?, currentAccount: Int, dialogId: Long, resourcesProvider: Theme.ResourcesProvider?) {
        if (otherItem == null) return
        if (InuConfig.LOCAL_PROFILE_PHOTOS.value && DialogObject.isUserDialog(dialogId) && canHideMessagesFrom(currentAccount, dialogId)) {
            val label = if (LocalProfilePhotos.hidden(currentAccount, dialogId)) R.string.InuLocalProfilePhotoShow else R.string.InuLocalProfilePhotoHide
            otherItem.addSubItem(ACTION_TOGGLE_LOCAL_PHOTO, R.drawable.msg_photos, LocaleController.getString(label))
        }
        if (!InuConfig.DISABLE_CHAT_BACKGROUNDS.value && getRawDialogWallpaper(currentAccount, dialogId) != null) {
            val hidden = ChatHelper.isRemoveWallpaperSetForDialog(currentAccount, dialogId)
            val label = if (hidden) R.string.InuShowCustomWallpaper else R.string.InuHideCustomWallpaper
            otherItem.addSubItem(
                ACTION_TOGGLE_HIDE_WALLPAPER,
                R.drawable.menu_feature_wallpaper,
                LocaleController.getString(label),
            )
        }
        if (!InuConfig.DISABLE_CHAT_THEMES.value && hasRawDialogTheme(currentAccount, dialogId)) {
            val hidden = ChatHelper.isRemoveThemeSetForDialog(currentAccount, dialogId)
            val label = if (hidden) R.string.InuShowCustomTheme else R.string.InuHideCustomTheme
            otherItem.addSubItem(
                ACTION_TOGGLE_HIDE_THEME,
                R.drawable.msg_theme,
                LocaleController.getString(label),
            )
        }
        if (BlockedMessagesHelper.isShadowBanEnabled() && canHideMessagesFrom(currentAccount, dialogId)) {
            val hidden = BlockedMessagesHelper.isExtraHidden(currentAccount, dialogId)
            val label = if (hidden) R.string.InuShadowUnbanUser else R.string.InuShadowBanUser
            otherItem.addSubItem(
                ACTION_TOGGLE_HIDE_MESSAGES,
                R.drawable.entiny_user_x,
                LocaleController.getString(label),
            )
        }
        if (isRegularForum(currentAccount, dialogId)) {
            ForumDisplayHelper.addProfileMenuItem(fragment, otherItem, currentAccount, -dialogId, resourcesProvider)
        }
        val isSelf = dialogId > 0 && dialogId == UserConfig.getInstance(currentAccount).clientUserId
        if (dialogId > 0 && !isSelf) {
            val watching = desu.inugram.helpers.security.PresenceHelper.isWatched(currentAccount, dialogId)
            val label = if (watching) R.string.InuPresenceUnwatchUser else R.string.InuPresenceWatchUser
            otherItem.addSubItem(
                ACTION_TOGGLE_PRESENCE_WATCH,
                R.drawable.entiny_eye,
                LocaleController.getString(label),
            )
        }
        // entiny: per-chat overrides work without the global mode, so the entry is always offered
        if (!isSelf && dialogId != 0L) {
            val ghosted = GhostHelper.isGhostActiveForDialog(currentAccount, dialogId)
            otherItem.addSubItem(
                ACTION_TOGGLE_GHOST_DIALOG,
                if (ghosted) R.drawable.inu_ghost_filled else R.drawable.inu_ghost,
                LocaleController.getString(R.string.InuGhostMode),
            )

            if (GhostHelper.shouldSuppressRead(dialogId, currentAccount)) {
                otherItem.addSubItem(
                    ACTION_MARK_AS_READ,
                    R.drawable.msg_markread,
                    LocaleController.getString(R.string.InuMarkChatAsRead),
                )
            }
        }
        if (ArchiveExclusionHelper.canToggle(currentAccount, dialogId, ArchiveScope.Kind.DELETED)) {
            otherItem.addSubItem(
                ACTION_DELETE_EXCLUSION,
                R.drawable.inu_delete_exclusion,
                LocaleController.getString(R.string.InuDeleteExclusion),
            )
        }
        if (ArchiveExclusionHelper.canToggle(currentAccount, dialogId, ArchiveScope.Kind.EDITED)) {
            otherItem.addSubItem(
                ACTION_EDIT_EXCLUSION,
                R.drawable.inu_edit_exclusion,
                LocaleController.getString(R.string.InuEditExclusion),
            )
        }
        if (InuConfig.SAVE_USER_INFO.value && !isSelf && dialogId > 0L) {
            otherItem.addSubItem(
                ACTION_SHOW_CONTACT_CHANGES,
                R.drawable.entiny_ai_summary,
                LocaleController.getString(R.string.InuContactChanges),
            )
        }
        if (InuConfig.LOCAL_NAMES.value && dialogId != 0L && !DialogObject.isEncryptedDialog(dialogId)) {
            otherItem.addSubItem(
                ACTION_EDIT_LOCAL_NAME,
                R.drawable.msg_edit,
                LocaleController.getString(R.string.InuLocalName),
            )
        }
        if (InuConfig.CHAT_EXPORT.value && dialogId != 0L && !DialogObject.isEncryptedDialog(dialogId)) {
            otherItem.addSubItem(
                ACTION_EXPORT_CHAT,
                R.drawable.msg_share_solar,
                LocaleController.getString(R.string.InuChatExport),
            )
        }
        if (isSelf) {
            otherItem.addSubItem(
                ACTION_DELETE_PROFILE_PHOTOS,
                R.drawable.entiny_trash,
                LocaleController.getString(R.string.InuDeleteProfilePhotos),
            )
        } else if (SelfMessageWipeHelper.canDelete(currentAccount, dialogId)) {
            otherItem.addSubItem(
                ACTION_DELETE_MY_MESSAGES,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.InuDeleteMyMessages),
            )
        }
        // #if PLUGINS
        addPluginItems(otherItem, currentAccount, dialogId)
        // #endif
    }

    // #if PLUGINS
    // --- plugin rows (inu.registerProfileAction) ---

    /**
     * keyed by the menu the rows were drawn into, since a profile is rebuilt rather than reused.
     * The state never holds that menu back: it is this map's key, and a weak one.
     */
    private class ProfilePluginMenu(val surface: ActionSurface) {
        var rows = emptyList<ActionRow>()
        var shownKeys = emptyList<ActionKey>()
        var generation = 0
    }

    private val pluginMenus = WeakHashMap<ActionBarMenuItem, ProfilePluginMenu>()
    private var watchingActions = false

    /**
     * The rows land one globalQueue hop later (an engine cannot be entered from the ui thread), so
     * they are rendered when the menu is *built* - which for a profile is when it opens, well
     * before the user taps the overflow.
     */
    private fun addPluginItems(otherItem: ActionBarMenuItem, currentAccount: Int, dialogId: Long) {
        val state = ProfilePluginMenu(ActionSurface.profile(currentAccount, dialogId))
        pluginMenus[otherItem] = state
        watchPluginActions()
        if (!PluginActions.hasRows(PluginActions.KIND_PROFILE)) return
        refreshPluginItems(otherItem, state)
    }

    /**
     * a profile's menu is built when it opens and lives as long as it, so a plugin that registers
     * or drops a row while it is on screen - a reload, which dev mode does on every push - would
     * otherwise be answered by rows drawn for an engine that is gone.
     */
    private fun watchPluginActions() {
        if (watchingActions) return
        watchingActions = true
        PluginActions.watchCounts {
            for ((otherItem, state) in pluginMenus.entries.toList()) refreshPluginItems(otherItem, state)
        }
    }

    private fun refreshPluginItems(otherItem: ActionBarMenuItem, state: ProfilePluginMenu) {
        // a render with no dynamic rows answers without leaving the ui thread, so two refreshes can
        // land out of order
        state.generation++
        val generation = state.generation
        PluginActions.render(PluginActions.KIND_PROFILE, state.surface) { rows ->
            if (pluginMenus[otherItem] !== state || state.generation != generation) return@render
            state.rows = rows
            val keys = rows.map { it.key }
            for (key in state.shownKeys) {
                if (key !in keys) otherItem.hideSubItem(PluginActions.optionIdFor(key))
            }
            for (row in rows) {
                val id = PluginActions.optionIdFor(row.key)
                val cell = if (otherItem.hasSubItem(id)) {
                    otherItem.showSubItem(id)
                    otherItem.getSubItem(id) as? ActionBarMenuSubItem
                } else {
                    otherItem.addSubItem(id, R.drawable.msg_settings_old, row.text)
                }
                if (cell != null) {
                    // the cell outlives the engine that drew it, so a reload may have renamed it
                    PluginIcons.setIcon(cell, row.text, row.icon, row.owner, R.drawable.msg_settings_old)
                    PluginActions.bindSecondaryCallback(cell, row, state.surface) { otherItem.closeSubMenu() }
                }
            }
            state.shownKeys = keys
        }
    }

    private fun dispatchPluginItem(id: Int, otherItem: ActionBarMenuItem?, currentAccount: Int, dialogId: Long): Boolean {
        val state = pluginMenus[otherItem] ?: return false
        val row = PluginActions.rowAt(state.rows, id) ?: return false
        PluginActions.dispatch(row, state.surface)
        return true
    }

    // #endif

    private fun canHideMessagesFrom(currentAccount: Int, dialogId: Long): Boolean {
        if (dialogId > 0) return dialogId != UserConfig.getInstance(currentAccount).clientUserId
        val chat = MessagesController.getInstance(currentAccount).getChat(-dialogId)
        return ChatObject.isChannelAndNotMegaGroup(chat)
    }

    private fun isRegularForum(currentAccount: Int, dialogId: Long): Boolean {
        if (dialogId >= 0) return false
        val chat = MessagesController.getInstance(currentAccount).getChat(-dialogId)
        return ChatObject.isForum(chat) && !ChatObject.isMonoForum(chat)
    }

    @JvmStatic
    fun handleMenuClick(id: Int, otherItem: ActionBarMenuItem?, currentAccount: Int, dialogId: Long): Boolean {
        // #if PLUGINS
        if (id >= PluginActions.OPTION_BASE) return dispatchPluginItem(id, otherItem, currentAccount, dialogId)
        // #endif
        when (id) {
            ACTION_TOGGLE_LOCAL_PHOTO -> {
                LocalProfilePhotos.toggle(currentAccount, dialogId)
                val label = if (LocalProfilePhotos.hidden(currentAccount, dialogId)) R.string.InuLocalProfilePhotoShow else R.string.InuLocalProfilePhotoHide
                (otherItem?.getSubItem(id) as? ActionBarMenuSubItem)?.setText(LocaleController.getString(label))
            }
            ACTION_TOGGLE_HIDE_WALLPAPER -> ChatHelper.toggleRemoveWallpaper(currentAccount, dialogId)
            ACTION_TOGGLE_HIDE_THEME -> ChatHelper.toggleRemoveTheme(currentAccount, dialogId)
            ACTION_TOGGLE_HIDE_MESSAGES -> {
                val added = BlockedMessagesHelper.toggleExtraHidden(currentAccount, dialogId)
                (otherItem?.getSubItem(ACTION_TOGGLE_HIDE_MESSAGES) as? ActionBarMenuSubItem)?.setText(
                    LocaleController.getString(if (added) R.string.InuShadowUnbanUser else R.string.InuShadowBanUser),
                )
                val name = when {
                    dialogId > 0 -> MessagesController.getInstance(currentAccount).getUser(dialogId)?.let(UserObject::getUserName)
                    dialogId < 0 -> MessagesController.getInstance(currentAccount).getChat(-dialogId)?.title
                    else -> null
                }.takeUnless { it.isNullOrBlank() } ?: "ID $dialogId"
                val text = LocaleController.formatString(
                    if (added) R.string.InuShadowBanAdded else R.string.InuShadowBanRemoved,
                    name,
                )
                BulletinFactory.global().createSimpleBulletin(R.raw.info, text).show()
            }
            ACTION_EDIT_LOCAL_NAME -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                LocalNameHelper.showEditor(fragment, currentAccount, dialogId)
            }
            ACTION_SHOW_CONTACT_CHANGES -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                ContactChangesHelper.showLog(fragment, currentAccount, dialogId)
            }
            ACTION_TOGGLE_GHOST_DIALOG -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                GhostHelper.showChatOverridesDialog(fragment, currentAccount, dialogId)
            }
            ACTION_DELETE_EXCLUSION -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                ArchiveExclusionHelper.showDialog(fragment, currentAccount, dialogId, ArchiveScope.Kind.DELETED)
            }
            ACTION_EDIT_EXCLUSION -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                ArchiveExclusionHelper.showDialog(fragment, currentAccount, dialogId, ArchiveScope.Kind.EDITED)
            }
            ACTION_MARK_AS_READ -> {
                GhostHelper.markDialogAsRead(currentAccount, dialogId)
                BulletinFactory.global().createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.InuMarkChatAsReadDone)).show()
            }
            ACTION_TOGGLE_PRESENCE_WATCH -> {
                val watching = desu.inugram.helpers.security.PresenceHelper.toggleWatch(currentAccount, dialogId) ?: return true
                val msg = if (watching) {
                    LocaleController.getString(R.string.InuPresenceWatchEnabledDone)
                } else {
                    LocaleController.getString(R.string.InuPresenceWatchDisabledDone)
                }
                BulletinFactory.global().createSimpleBulletin(R.raw.chats_infotip, msg).show()
            }
            ACTION_DELETE_PROFILE_PHOTOS -> {
                val activity = LaunchActivity.getLastFragment()?.parentActivity ?: LaunchActivity.instance ?: return true
                DeleteProfilePhotosSheet(activity, currentAccount).show()
            }
            ACTION_DELETE_MY_MESSAGES -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                SelfMessageWipeHelper.confirmAndDelete(fragment, currentAccount, dialogId)
            }
            ACTION_EXPORT_CHAT -> {
                val fragment = LaunchActivity.getLastFragment() ?: return true
                ChatExportHelper.start(fragment, currentAccount, dialogId)
            }
            ACTION_DEBUG_CLEAR_CACHE -> debugClearProfileCache(currentAccount, dialogId)
            else -> return false
        }
        return true
    }

    private fun debugClearProfileCache(currentAccount: Int, dialogId: Long) {
        val mc = MessagesController.getInstance(currentAccount)
        val mcCls = MessagesController::class.java
        val isUser = dialogId > 0
        val keyAbs = if (isUser) dialogId else -dialogId

        runCatching {
            val mapName = if (isUser) "fullUsers" else "fullChats"
            val loadedName = if (isUser) "loadedFullUsers" else "loadedFullChats"

            mcCls.getDeclaredField(mapName).apply { isAccessible = true }.let { f ->
                val map = f.get(mc) as LongSparseArray<*>
                map.remove(keyAbs)
            }
            mcCls.getDeclaredField(loadedName).apply { isAccessible = true }.let { f ->
                val arr = f.get(mc) as LongSparseLongArray
                arr.delete(keyAbs)
            }
        }.onFailure { FileLog.e(it) }

        runCatching {
            mcCls.getDeclaredField("dialogPhotos").apply { isAccessible = true }.let { f ->
                val map = f.get(mc) as LongSparseArray<*>
                map.remove(dialogId)
            }
        }.onFailure { FileLog.e(it) }

        runCatching {
            val sc = mc.storiesController
            StoriesController::class.java.getDeclaredField("allStoriesMap").apply { isAccessible = true }.let { f ->
                val map = f.get(sc) as LongSparseArray<*>
                map.remove(dialogId)
            }
            sc.dialogIdToMaxReadId.delete(dialogId)
        }.onFailure { FileLog.e(it) }

        runCatching {
            StarsController.getInstance(currentAccount).invalidateProfileGifts(dialogId)
        }.onFailure { FileLog.e(it) }

        val storage = MessagesStorage.getInstance(currentAccount)
        storage.storageQueue.postRunnable {
            runCatching {
                val db = storage.database
                val settingsTable = if (isUser) "user_settings" else "chat_settings_v2"
                db.executeFast("DELETE FROM $settingsTable WHERE uid = $keyAbs").stepThis().dispose()
                db.executeFast("DELETE FROM media_v4 WHERE uid = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM media_counts_v2 WHERE uid = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM dialog_photos WHERE uid = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM dialog_photos_count WHERE uid = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM stories WHERE dialog_id = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM stories_counter WHERE dialog_id = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM profile_stories WHERE dialog_id = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM profile_stories_albums WHERE dialog_id = $dialogId").stepThis().dispose()
                db.executeFast("DELETE FROM profile_stories_albums_links WHERE dialog_id = $dialogId").stepThis().dispose()
            }.onFailure { FileLog.e(it) }
        }

        Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(R.string.InuProfileCacheCleared), Toast.LENGTH_LONG).show()
    }

    @JvmStatic
    fun formatId(userId: Long, chat: org.telegram.tlgen.TLGen_Chat?): String {
        val isBotApi = InuConfig.PROFILE_ID_MODE.value == InuConfig.ProfileIdModeItem.BOT_API_ID
        if (userId != 0L) {
            return userId.toString()
        }

        if (chat != null) {
            if (!isBotApi) return chat.id.toString()
            if (ChatObject.isChannel(chat)) return (-1000000000000L - chat.id).toString()
            return (-chat.id).toString()
        }

        return ""
    }

    @JvmStatic
    fun getIdSubtitle(user: org.telegram.tlgen.TLGen_User?, chat: org.telegram.tlgen.TLGen_Chat?): String {
        return getDcString(user, chat).ifEmpty { LocaleController.getString(R.string.InuProfileId) }
    }

    @JvmStatic
    fun onIdRowClick(
        fragment: BaseFragment,
        clipBackground: Drawable?,
        view: View,
        userId: Long,
        chatId: Long,
        accountInstance: AccountInstance,
    ) {
        val messagesController = accountInstance.messagesController;
        val chat = if (chatId != 0L) messagesController.getChat(chatId) else null
        val text = formatId(userId, chat)
        if (text.isEmpty()) return

        ItemOptions.makeOptions(fragment, view)
            .setScrimViewBackground(clipBackground)
            .setLongPressSelectionEnabled(false)
            .add(R.drawable.msg_copy, LocaleController.getString(R.string.Copy)) {
                AndroidUtilities.addToClipboard(text)
                if (AndroidUtilities.shouldShowClipboardToast()) {
                    BulletinFactory.of(fragment).createCopyBulletin(
                        LocaleController.getString(R.string.InuProfileIdCopied)
                    ).show()
                }
            }.add(R.drawable.entiny_code, LocaleController.getString(R.string.InuShowJson)) {
                val items = arrayListOf<TLObject>()
                if (userId != 0L) {
                    val user = messagesController.getUser(userId)
                    if (user != null) items.add(user)
                    val userFull = messagesController.getUserFull(userId)
                    if (userFull != null) items.add(userFull)
                    val botInfo = accountInstance.mediaDataController.getBotInfoCached(userId, userId)
                    if (botInfo != null) items.add(botInfo)
                } else {
                    if (chat != null) items.add(chat)
                    val chatFull = messagesController.getChatFull(chatId)
                    if (chatFull != null) items.add(chatFull)
                }
                WebAppHelper.openTlViewer(fragment, items)
            }.let { opts ->
                if (userId == 0L && chat != null) {
                    ProfileDates.summary(fragment, chat)?.let {
                        opts.addGap()
                        opts.addText(it, 13)
                    }
                }
                addDates(fragment, opts, userId, chatId)
                opts
            }.show()
    }

    @JvmStatic
    fun showStopBotAlert(fragment: BaseFragment, user: org.telegram.tlgen.TLGen_User) {
        val activity = fragment.parentActivity ?: return
        val dialog = AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuStopBot))
            .setMessage(
                AndroidUtilities.replaceTags(
                    LocaleController.formatString(R.string.InuStopBotAlert, UserObject.getUserName(user))
                )
            )
            .setPositiveButton(LocaleController.getString(R.string.InuStopBotAction)) { _, _ ->
                MessagesController.getInstance(fragment.currentAccount).blockPeer(user.id)
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.ic_ban, LocaleController.getString(R.string.InuStopBotDone))
                        .show()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog)
        (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)
            ?.setTextColor(fragment.getThemedColor(Theme.key_text_RedBold))
    }

    private data class RegDateEntry(val id: Long, val date: Long)

    private val regDateEntries: List<RegDateEntry> by lazy { loadRegDateData() }

    private fun loadRegDateData(): List<RegDateEntry> {
        return try {
            val json = ApplicationLoader.applicationContext.assets.open("id_date.json")
                .bufferedReader().use { it.readText() }
            val data = JSONArray(json)
            List(data.length()) { i ->
                val pair = data.getJSONArray(i)
                RegDateEntry(pair.getLong(0), pair.getLong(1))
            }
        } catch (e: Exception) {
            FileLog.e(e)
            emptyList()
        }
    }

    private fun formatShortDate(dateMs: Long): String {
        desu.inugram.helpers.chat.ChatCalendar.format(dateMs / 1000L)?.let { return it }
        val date = Date(dateMs)
        return runCatching {
            FastDateFormat.getDateInstance(FastDateFormat.MEDIUM, LocaleController.getInstance().currentLocale).format(date)
        }.getOrElse {
            LocaleController.getInstance().formatterYear.format(date)
        }
    }

    private fun getRegDate(userId: Long): String? {
        val list = regDateEntries
        if (list.isEmpty()) return null
        for (i in 1 until list.size) {
            val a = list[i - 1]
            val b = list[i]
            if (userId in a.id..b.id) {
                val t = (userId - a.id).toDouble() / (b.id - a.id)
                val date = (a.date + t * (b.date - a.date)) * 1000.0
                return "~ " + formatShortDate(Math.round(date))
            }
        }
        if (userId <= list.first().id) return formatShortDate(list.first().date * 1000L)
        return "> " + formatShortDate(list.last().date * 1000L)
    }

    private fun hasRegDate(userId: Long, chat: org.telegram.tlgen.TLGen_Chat?): Boolean =
        InuConfig.SHOW_PROFILE_REG_DATE.value && (userId != 0L || chat != null && (ProfileDates.valid(chat.date) || ChatObject.isChannel(chat)))

    // entiny: the date lives behind an icon in the ID row, the row of its own stays only when that row is off
    @JvmStatic
    fun shouldShowRegDateRow(userId: Long, chat: org.telegram.tlgen.TLGen_Chat?): Boolean =
        !shouldShowIdRow() && hasRegDate(userId, chat)

    @JvmStatic
    fun bindRegDateIcon(fragment: BaseFragment, cell: TextDetailCell, color: Int, userId: Long, chatId: Long): Drawable? {
        val chat = if (chatId != 0L) fragment.messagesController.getChat(chatId) else null
        if (!hasRegDate(userId, chat) || getRegDateValue(userId, chat).isEmpty()) return null
        val icon = ContextCompat.getDrawable(cell.context, R.drawable.msg_calendar2)?.mutate() ?: return null
        icon.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY)
        val label = if (userId == 0L) R.string.InuProfileDates else R.string.InuProfileRegDate
        cell.setImage(icon, LocaleController.getString(label))
        cell.setImageClickListener { showRegDate(fragment, userId, chatId) }
        return icon
    }

    private fun addDates(fragment: BaseFragment, opts: ItemOptions, userId: Long, chatId: Long) {
        val chat = ProfileDates.context(fragment, userId, chatId) ?: return
        opts.add(R.drawable.msg_calendar2, LocaleController.getString(R.string.InuProfileDates)) {
            ProfileDates.show(fragment, chat, userId, if (userId == 0L) "" else getRegDate(userId).orEmpty())
        }
    }

    private fun showRegDate(fragment: BaseFragment, userId: Long, chatId: Long) {
        val chat = if (chatId != 0L) fragment.messagesController.getChat(chatId) else null
        val value = getRegDateValue(userId, chat)
        ProfileDates.context(fragment, userId, chatId)?.let {
            ProfileDates.show(fragment, it, userId, value)
            return
        }
        if (value.isEmpty()) return
        val title = if (userId != 0L) LocaleController.getString(R.string.InuProfileRegDateApprox)
        else getRegDateSubtitle(userId, chat, null)
        BulletinFactory.of(fragment).createSimpleBulletin(title, value.removePrefix("~ ")).show()
    }

    private fun copyRegDate(fragment: BaseFragment, value: String) {
        AndroidUtilities.addToClipboard(value)
        if (AndroidUtilities.shouldShowClipboardToast()) {
            BulletinFactory.of(fragment).createCopyBulletin(
                LocaleController.getString(R.string.InuProfileRegDateCopied)
            ).show()
        }
    }

    @JvmStatic
    fun copyChatHandle(fragment: BaseFragment, chat: org.telegram.tlgen.TLGen_Chat?): Boolean {
        if (!InuConfig.COPY_USERNAME_AS_HANDLE.value) return false
        val username = ChatObject.getPublicUsername(chat) ?: return false
        AndroidUtilities.addToClipboard("@$username")
        BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.UsernameCopied)).show()
        return true
    }

    @JvmStatic
    fun getRestrictionsText(user: org.telegram.tlgen.TLGen_User?, full: org.telegram.tlgen.TLGen_UserFull?, chat: org.telegram.tlgen.TLGen_Chat?): String {
        val reasons = OpenUnavailableHelper.reasonText(user?.restriction_reason ?: chat?.restriction_reason)
        return listOf(getLimitsText(user, full), reasons).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun getLimitsText(user: org.telegram.tlgen.TLGen_User?, full: org.telegram.tlgen.TLGen_UserFull?): String {
        if (!InuConfig.PROFILE_RESTRICTIONS.value || user == null || full == null) return ""
        if (user.self || user.bot || user.deleted || UserObject.isService(user.id)) return ""
        return listOfNotNull(
            LocaleController.getString(R.string.InuRestrictionNoVoice).takeIf { full.voice_messages_forbidden },
            LocaleController.getString(R.string.InuRestrictionNoCalls).takeIf { !full.phone_calls_available },
            LocaleController.getString(R.string.InuRestrictionPremium).takeIf { full.contact_require_premium },
            full.send_paid_messages_stars.takeIf { it > 0 }?.let { LocaleController.formatString(R.string.InuRestrictionPaid, it) },
            LocaleController.getString(R.string.InuRestrictionReadTime).takeIf { full.read_dates_private },
        ).joinToString("  ·  ")
    }

    @JvmStatic
    fun getDc(user: org.telegram.tlgen.TLGen_User?, chat: org.telegram.tlgen.TLGen_Chat?): Int {
        if (user?.photo is TLRPC.TL_userProfilePhoto) {
            return (user.photo as TLRPC.TL_userProfilePhoto).dc_id
        }
        if (chat?.photo is TLRPC.TL_chatPhoto) {
            return (chat.photo as TLRPC.TL_chatPhoto).dc_id
        }
        if (user != null && user.id == UserConfig.getInstance(UserConfig.selectedAccount).clientUserId) {
            return ConnectionsManager.getInstance(UserConfig.selectedAccount).currentDatacenterId
        }
        return 0
    }

    @JvmStatic
    fun getDcString(user: org.telegram.tlgen.TLGen_User?, chat: org.telegram.tlgen.TLGen_Chat?): String {
        val dc = getDc(user, chat)
        if (dc <= 0) return ""
        return when (dc) {
            1 -> "DC1 (MIA, Miami, US)"
            2 -> "DC2 (AMS, Amsterdam, NL)"
            3 -> "DC3 (MIA, Miami, US)"
            4 -> "DC4 (AMS, Amsterdam, NL)"
            5 -> "DC5 (SIN, Singapore, SG)"
            else -> "DC$dc"
        }
    }

    private fun isJoinDate(chat: org.telegram.tlgen.TLGen_Chat): Boolean =
        ChatObject.isChannel(chat) && !ChatObject.isNotInChat(chat) && !chat.creator && ProfileDates.valid(chat.date)

    @JvmStatic
    fun getRegDateValue(userId: Long, chat: org.telegram.tlgen.TLGen_Chat?): String {
        if (userId != 0L) {
            return getRegDate(userId) ?: ""
        }
        if (chat != null) {
            if (ChatObject.isChannel(chat) && !isJoinDate(chat)) return LocaleController.getString(R.string.InuProfileDates)
            if (ProfileDates.valid(chat.date)) return ProfileDates.format(chat.date)
        }
        return ""
    }

    @JvmStatic
    fun getRegDateSubtitle(userId: Long, chat: org.telegram.tlgen.TLGen_Chat?, user: org.telegram.tlgen.TLGen_User?): String {
        if (userId == 0L && chat != null && ChatObject.isChannel(chat) && !isJoinDate(chat)) return LocaleController.getString(R.string.Calendar)
        val joinOnly = userId == 0L && chat != null && isJoinDate(chat)
        return LocaleController.getString(if (joinOnly) R.string.InuProfileJoinDate else R.string.InuProfileRegDate)
    }

    @JvmStatic
    fun onRegDateRowClick(
        fragment: BaseFragment,
        clipBackground: Drawable?,
        view: View,
        userId: Long,
        chatId: Long,
        accountInstance: AccountInstance,
    ) {
        val messagesController = accountInstance.messagesController
        val chat = if (chatId != 0L) messagesController.getChat(chatId) else null
        val textToCopy = getRegDateValue(userId, chat)
        if (textToCopy.isEmpty()) return

        ItemOptions.makeOptions(fragment, view)
            .setScrimViewBackground(clipBackground)
            .let { opts ->
                if (userId != 0L || chat == null || !ChatObject.isChannel(chat) || isJoinDate(chat)) {
                    opts.add(R.drawable.msg_copy, LocaleController.getString(R.string.Copy)) { copyRegDate(fragment, textToCopy) }
                }
                addDates(fragment, opts, userId, chatId)
                opts
            }
            .show()
    }

    @JvmStatic
    fun openProfileOrChat(fragment: BaseFragment, view: View, dialogId: Long): Boolean {
        val args = Bundle()
        val openAsChat: Boolean
        if (dialogId > 0) {
            if (fragment.messagesController.getUser(dialogId) == null) return false
            args.putLong("user_id", dialogId)
            openAsChat = false
        } else {
            val chat = fragment.messagesController.getChat(-dialogId) ?: return false
            args.putLong("chat_id", -dialogId)
            openAsChat = ChatObject.isChannelAndNotMegaGroup(chat)
        }
        fragment.presentFragment(if (openAsChat) ChatActivity(args) else ProfileActivity(args))
        return true
    }
}
