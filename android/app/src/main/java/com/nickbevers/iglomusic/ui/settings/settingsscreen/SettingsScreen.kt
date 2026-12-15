package com.nickbevers.iglomusic.ui.settings.settingsscreen

import com.nickbevers.iglomusic.ui.settings.phonefolders.PhoneFolders
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadsummary.DownloadSpaceUsed
import com.nickbevers.iglomusic.ui.downloads.downloadsyncstatus.DownloadSyncStatus
import com.nickbevers.iglomusic.ui.settings.clearhistorysetting.ClearHistorySetting
import com.nickbevers.iglomusic.ui.settings.mobiledata.MobileDataSetting
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun SettingsScreen(
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit,
    downloads: DownloadsViewModel,
) {
    val app = LocalContext.current.applicationContext as IgloMusicApplication
    val streaming = app.streamingSettings
    val streamOnMobileData by streaming.streamOnMobileData.collectAsStateWithLifecycle()
    val allowed by downloads.downloadOnMobileData.collectAsStateWithLifecycle()
    val saving by downloads.savingMobileData.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.xl),
    ) {
        SettingsSection(R.string.phone_music) { PhoneFolders(app.phoneMusic) }
        SettingsSection(R.string.theme_label) {
            Column(Modifier.selectableGroup()) {
                for (theme in Appearance.entries) {
                    val selected = appearance == theme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onAppearanceChange(theme) },
                            )
                            .padding(horizontal = IgloSpacing.md, vertical = IgloSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(theme.shortLabel),
                            color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        RadioButton(selected = selected, onClick = null)
                    }
                }
            }
        }
        SettingsSection(R.string.download_settings_heading) {
            DownloadSpaceUsed(downloads)
            DownloadSyncStatus(downloads)
            MobileDataSetting(
                R.string.download_mobile_data,
                R.string.download_mobile_data_explanation,
                allowed,
                !saving,
                downloads::setDownloadOnMobileData,
            )
        }
        SettingsSection(R.string.settings_playback_heading) {
            MobileDataSetting(
                R.string.stream_mobile_data,
                R.string.stream_mobile_data_explanation,
                streamOnMobileData,
                true,
                streaming::setStreamOnMobileData,
            )
        }
        SettingsSection(R.string.settings_history_heading) {
            ClearHistorySetting(app.listeningHistory)
        }
    }
}

@Composable
private fun SettingsSection(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}
