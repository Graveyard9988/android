package desu.inugram.helpers.profile

import desu.inugram.InuConfig

object StorySelectionHelper {
    // entiny: read from SharedMediaLayout, which lets stories on any profile be selected while this is on
    @JvmStatic
    fun enabled(): Boolean = InuConfig.PROFILE_MEDIA_SELECTION.value
}
