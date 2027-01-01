package desu.inugram.helpers.chat

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import desu.inugram.InuHooks
import org.telegram.ui.DialogsActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity

class SplitConversation private constructor(private val ids: LongArray) : BaseFragment() {
    private val panes = ArrayList<INavigationLayout>()
    private var active = 0
    private var ratio = 0.5f
    private var generation = -1L
    private var owner = 0L

    private fun valid() = owner != 0L && InuHooks.isCurrentSlot(currentAccount, generation) &&
        UserConfig.getInstance(currentAccount).clientUserId == owner

    override fun onFragmentCreate(): Boolean {
        generation = InuHooks.slotGeneration(currentAccount)
        owner = UserConfig.getInstance(currentAccount).clientUserId
        return valid() && super.onFragmentCreate()
    }

    companion object {
        @JvmStatic fun pick(chat: ChatActivity) {
            val account = chat.currentAccount
            val generation = InuHooks.slotGeneration(account)
            val first = chat.dialogId
            if (first == 0L || DialogObject.isEncryptedDialog(first)) return
            val picker = DialogsActivity(Bundle().apply {
                putBoolean("onlySelect", true)
                putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
                putBoolean("canSelectTopics", false)
            })
            picker.setCurrentAccount(account)
            picker.setDelegate { _, selected, _, _, _, _, _, _ ->
                val second = selected.firstOrNull()?.dialogId ?: return@setDelegate false
                if (chat.isFinished || chat.currentAccount != account || !InuHooks.isCurrentSlot(account, generation) ||
                    second == 0L || second == first || DialogObject.isEncryptedDialog(second) ||
                    !UserConfig.getInstance(account).isClientActivated) return@setDelegate false
                val args = Bundle()
                if (second > 0) args.putLong("user_id", second) else args.putLong("chat_id", -second)
                if (!chat.messagesController.checkCanOpenChat(args, picker)) return@setDelegate false
                val host = SplitConversation(longArrayOf(first, second))
                host.setCurrentAccount(account)
                picker.presentFragment(host, true)
            }
            chat.presentFragment(picker)
        }
    }

    override fun createActionBar(context: Context): ActionBar? = null

    override fun createView(context: Context): View {
        dispose()
        if (!valid()) {
            val empty = View(context)
            fragmentView = empty
            empty.post { if (!isFinished && fragmentView === empty) finishFragment() }
            return empty
        }
        val root = LinearLayout(context)
        root.orientation = if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        fragmentView = root
        val divider = View(context)
        divider.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
        for (index in ids.indices) {
            val layout = INavigationLayout.newLayout(context, false)
            layout.setFragmentStack(ArrayList<BaseFragment>())
            layout.setRemoveActionBarExtraHeight(index == 1 && root.orientation == LinearLayout.VERTICAL)
            layout.setDelegate(object : INavigationLayout.INavigationLayoutDelegate {
                override fun needCloseLastFragment(layout: INavigationLayout): Boolean {
                    if (layout.fragmentStack.size > 1) return true
                    if (!isFinished) finishFragment()
                    return false
                }
            })
            panes.add(layout)
            val box = object : LinearLayout(context) {
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN && active != index) {
                        panes.getOrNull(active)?.view?.findFocus()?.clearFocus()
                        active = index
                    }
                    return super.dispatchTouchEvent(ev)
                }
            }
            box.addView(layout.view, -1, -1)
            root.addView(box)
            if (index == 0) root.addView(divider)
            val child = ChatActivity.of(ids[index])
            child.arguments.putBoolean("inu_split_pane", true)
            child.setCurrentAccount(currentAccount)
            if (!layout.addFragmentToStack(child)) {
                root.post { if (fragmentView === root && !isFinished) finishFragment() }
                break
            }
            // addFragmentToStack already attaches, resumes and shows its child.
        }
        fun resize() {
            if (root.childCount != 3) return
            val vertical = root.orientation == LinearLayout.VERTICAL
            for (i in 0..2) {
                val size = if (i == 1) AndroidUtilities.dp(12f) else 0
                val weight = when (i) { 0 -> ratio; 2 -> 1f - ratio; else -> 0f }
                root.getChildAt(i).layoutParams = LinearLayout.LayoutParams(
                    if (vertical) -1 else size, if (vertical) size else -1, weight)
            }
        }
        resize()
        val pos = IntArray(2)
        divider.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_MOVE && root.width > 0 && root.height > 0) {
                root.getLocationOnScreen(pos)
                val value = when {
                    root.orientation == LinearLayout.VERTICAL -> (event.rawY - pos[1]) / root.height
                    root.layoutDirection == View.LAYOUT_DIRECTION_RTL -> 1f - (event.rawX - pos[0]) / root.width
                    else -> (event.rawX - pos[0]) / root.width
                }
                ratio = value.coerceIn(0.3f, 0.7f)
                resize()
            }
            true
        }
        return root
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val root = fragmentView as? LinearLayout ?: return
        val vertical = newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE
        root.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (i in 0 until root.childCount) {
            val size = if (i == 1) AndroidUtilities.dp(12f) else 0
            val lp = root.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            lp.width = if (vertical) -1 else size
            lp.height = if (vertical) size else -1
        }
        panes.forEachIndexed { index, pane ->
            pane.setRemoveActionBarExtraHeight(vertical && index == 1)
            pane.lastFragment?.actionBar?.setOccupyStatusBar(!vertical || index == 0)
            pane.lastFragment?.onConfigurationChanged(newConfig)
        }
        root.requestLayout()
    }

    override fun onResume() {
        super.onResume()
        if (!valid()) {
            finishFragment()
            return
        }
        panes.forEach { if (it.lastFragment?.isPaused == true) it.onResume() }
    }

    override fun onPause() {
        panes.forEach { if (it.lastFragment?.isPaused == false) it.onPause() }
        super.onPause()
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        if (!super.onBackPressed(invoked)) return false
        val pane = panes.getOrNull(active) ?: return true
        if (pane.fragmentStack.size <= 1) return pane.lastFragment?.onBackPressed(invoked) ?: true
        if (invoked) pane.onBackPressed()
        return false
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (valid()) panes.getOrNull(active)?.lastFragment?.onActivityResultFragment(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResultFragment(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (valid()) panes.getOrNull(active)?.lastFragment?.onRequestPermissionsResultFragment(requestCode, permissions, grantResults)
    }

    private fun dispose() {
        for (pane in panes) {
            pane.setDelegate(null)
            pane.fragmentStack.toList().forEach { pane.removeFragmentFromStack(it, true) }
        }
        panes.clear()
    }

    override fun onFragmentDestroy() {
        dispose()
        super.onFragmentDestroy()
    }
}
