package tv.zumros.app.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import tv.zumros.app.core.update.UpdateDevice
import tv.zumros.app.core.update.UpdateFlow

/**
 * Holds the mandatory update apart from the Activity, so a download goes on while a phone turns.
 * Release builds only: a debug build is never offered a release.
 */
internal class UpdateViewModel(device: UpdateDevice, clock: () -> Long, online: Flow<Boolean>) :
    ViewModel(),
    UpdateActions {

    val flow = UpdateFlow(device, viewModelScope, clock, online)

    override fun onUpdate() = flow.onUpdate()

    override fun onContinue() = flow.onContinue()
}
