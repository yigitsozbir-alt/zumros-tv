package tv.zumros.app.ui

import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.StreamBackup

/** Every action does nothing; test fakes override the ones they record. */
open class NoOpActions : TvActions {
    override fun onChannelStep(delta: Int) = Unit
    override fun onChannelSelected(key: String) = Unit
    override fun onRetry() = Unit
    override fun onShowInfo() = Unit
    override fun onOpenChannelList() = Unit
    override fun onBack() = Unit
    override fun onUseTestChannels() = Unit
    override fun onCloseChannelList() = Unit
    override fun onOpenCategories() = Unit
    override fun onCategorySelected(category: Category) = Unit
    override fun onOpenSearch() = Unit
    override fun onSearchQueryChanged(query: String) = Unit
    override fun onChannelOptions(key: String) = Unit
    override fun onToggleFavorite(key: String) = Unit
    override fun onToggleHidden(key: String) = Unit
    override fun onStartMove(key: String) = Unit
    override fun onMoveChannel(delta: Int) = Unit
    override fun onStartNumbering(key: String) = Unit
    override fun onNumberTextChanged(text: String) = Unit
    override fun onNumberSubmit() = Unit
    override fun onResetNumberingRequested(key: String) = Unit
    override fun onResetNumberingConfirmed() = Unit
    override fun onCloseEditor() = Unit
    override fun onRefreshPlaylist() = Unit
    override fun onOpenBackups(key: String) = Unit
    override fun onLinkBackup(key: String, backupKey: String) = Unit
    override fun onRemoveBackup(key: String, backup: StreamBackup) = Unit
    override fun onStartBackupAddress(key: String) = Unit
    override fun onBackupAddressChanged(text: String) = Unit
    override fun onBackupAddressSubmit() = Unit
    override fun onSignInModeSelected(mode: SignInMode) = Unit
    override fun onSignInServerChanged(text: String) = Unit
    override fun onSignInUsernameChanged(text: String) = Unit
    override fun onSignInPasswordChanged(text: String) = Unit
    override fun onSignInCodeChanged(text: String) = Unit
    override fun onTogglePasswordVisible() = Unit
    override fun onToggleRememberSession() = Unit
    override fun onSignInSubmit() = Unit
    override fun onOpenSources() = Unit
    override fun onSourceSelected(id: String) = Unit
    override fun onSyncNow() = Unit
    override fun onCreateDeviceCode() = Unit
    override fun onSignOut() = Unit
    override fun onWelcomeShown() = Unit
    override fun onCheckConnection() = Unit
    override fun onNewPairingCode() = Unit
    override fun onOpenSettings() = Unit
    override fun onSettingsSection(section: SettingsSection) = Unit
    override fun onCycleAspectMode() = Unit
    override fun onCycleBannerSeconds() = Unit
    override fun onToggleClockAlways() = Unit
    override fun onCycleBufferProfile() = Unit
    override fun onShowChannelInfo(key: String) = Unit
}
