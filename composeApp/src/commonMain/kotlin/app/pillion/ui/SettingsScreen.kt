package app.pillion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import app.pillion.core.xmax.XmaxAutoStopPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pillion.core.AppInfo
import app.pillion.core.ThemeMode
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    themeMode: ThemeMode,
    onThemeMode: (ThemeMode) -> Unit,
    dashSupported: Boolean = false,
    dashEnabled: Boolean = false,
    onSetUpDash: () -> Unit = {},
    onDisableDash: () -> Unit = {},
    autoStopMinutes: Int = XmaxAutoStopPolicy.DEFAULT_TIMEOUT_MINUTES,
    onAutoStopMinutes: (Int) -> Unit = {},
    btPromptEnabled: Boolean = true,
    onBtPromptEnabled: (Boolean) -> Unit = {},
    onTestBtPrompt: (() -> Unit)? = null,
    weatherAlertsEnabled: Boolean = true,
    onWeatherAlertsEnabled: (Boolean) -> Unit = {},
    weatherLocationGranted: Boolean = true,
    onRequestLocationPermission: (() -> Unit)? = null,
    onShareLogs: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val strings = AppStrings.current()
    val uriHandler = LocalUriHandler.current
    var showLicensesDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = strings.previewBackCd,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(strings.settingsTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        SectionHeader(strings.settingsAppearanceSection)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            val options = listOf(
                ThemeMode.SYSTEM to strings.settingsThemeSystem,
                ThemeMode.LIGHT to strings.settingsThemeLight,
                ThemeMode.DARK to strings.settingsThemeDark,
            )
            options.forEachIndexed { index, (mode, label) ->
                SegmentedButton(
                    selected = themeMode == mode,
                    onClick = { onThemeMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) {
                    Text(label)
                }
            }
        }

        if (dashSupported) {
            Spacer(Modifier.height(22.dp))
            SectionHeader(strings.settingsLiveMapSection)
            SettingsGroup {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (dashEnabled) strings.settingsLiveMapOn else strings.settingsLiveMapOff,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (dashEnabled) Color(0xFF4ADE80) else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            strings.settingsLiveMapSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (dashEnabled) {
                        OutlinedButton(onClick = onDisableDash, shape = RoundedCornerShape(12.dp)) {
                            Text(strings.settingsLiveMapDisable)
                        }
                    } else {
                        Button(onClick = onSetUpDash, shape = RoundedCornerShape(12.dp)) {
                            Text(strings.settingsLiveMapSetup)
                        }
                    }
                }
                if (dashEnabled) {
                    GroupDivider()
                    ActionRow(label = strings.settingsLiveMapRerun) { onSetUpDash() }
                }
            }
            Text(
                strings.settingsLiveMapFootnote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, top = 8.dp, end = 6.dp),
            )
        }

        Spacer(Modifier.height(22.dp))
        SectionHeader(strings.settingsTouringSection)
        SettingsGroup {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(
                    strings.settingsAutoStopTitle,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    strings.settingsAutoStopSub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val options = XmaxAutoStopPolicy.VALID_TIMEOUT_OPTIONS_MINUTES
                    options.forEachIndexed { index, mins ->
                        SegmentedButton(
                            selected = autoStopMinutes == mins,
                            onClick = { onAutoStopMinutes(mins) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        ) {
                            Text(if (mins == 0) strings.settingsAutoStopOff else "${mins}m")
                        }
                    }
                }
            }
            GroupDivider()
            ToggleRow(
                label = strings.settingsBtPromptTitle,
                subtitle = strings.settingsBtPromptSub,
                checked = btPromptEnabled,
                onCheckedChange = onBtPromptEnabled,
            )
            if (btPromptEnabled && onTestBtPrompt != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(
                        onClick = onTestBtPrompt,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            strings.settingsBtPromptTestBtn,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            GroupDivider()
            ToggleRow(
                label = strings.settingsWeatherTitle,
                subtitle = strings.settingsWeatherSub,
                checked = weatherAlertsEnabled,
                onCheckedChange = onWeatherAlertsEnabled,
            )
            if (weatherAlertsEnabled && !weatherLocationGranted && onRequestLocationPermission != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onRequestLocationPermission)
                        .padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        strings.settingsWeatherLocHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFF59E0B),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        strings.xmaxActionEnable,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (onShareLogs != null) {
            Spacer(Modifier.height(22.dp))
            SectionHeader(strings.settingsDiagSection)
            SettingsGroup {
                ActionRow(
                    label = strings.settingsShareLogs,
                    subtitle = strings.settingsShareLogsSub,
                    onClick = onShareLogs,
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        SectionHeader(strings.settingsAboutSection)
        SettingsGroup {
            AppIdentityRow(strings)
            GroupDivider()
            ActionRow(
                label = strings.settingsLicensesRow,
                subtitle = strings.settingsLicensesRowSub,
                onClick = { showLicensesDialog = true },
            )
        }

        Spacer(Modifier.height(20.dp))
    }

    if (showLicensesDialog) {
        LicensesDialog(
            strings = strings,
            onOpenPolyForm = { uriHandler.openUri(POLYFORM_LICENSE_URL) },
            onOpenUpstream = { uriHandler.openUri(REPO_URL) },
            onDismiss = { showLicensesDialog = false },
        )
    }
}

@Composable
private fun LicensesDialog(
    strings: Strings,
    onOpenPolyForm: () -> Unit,
    onOpenUpstream: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(strings.licenseDialogTitle, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    strings.licenseDialogIntro,
                    style = MaterialTheme.typography.bodySmall,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            strings.licenseDialogPolyformTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            strings.licenseDialogRequiredNotice,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            POLYFORM_LICENSE_URL,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenPolyForm,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(strings.licenseDialogUrlLabel)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                Text(
                    strings.licenseDialogThirdPartyTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    strings.licenseDialogThirdPartyBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = onOpenUpstream,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(strings.licenseDialogSourceLink)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.licenseDialogClose, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), content = content)
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
}

@Composable
private fun AppIdentityRow(strings: Strings) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XmaxRideLogo(size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(strings.brandName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "${strings.settingsVersionPrefix}${AppInfo.VERSION}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                strings.settingsBikeSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionRow(
    label: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ToggleRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
