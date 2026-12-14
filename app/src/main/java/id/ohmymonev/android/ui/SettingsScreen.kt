package id.ohmymonev.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.ohmymonev.android.BuildConfig
import id.ohmymonev.android.data.AppUpdateController
import id.ohmymonev.android.data.AppUpdatePhase
import id.ohmymonev.android.data.ModelStore
import id.ohmymonev.android.data.ModelTransferController
import id.ohmymonev.android.data.ModelTransferPhase
import id.ohmymonev.android.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsScreen(
    themeMode: ThemeMode,
    onSelectTheme: (ThemeMode) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val updatePhase by AppUpdateController.state.collectAsState()
    val transfer by ModelTransferController.state.collectAsState()
    var modelPresent by remember { mutableStateOf(false) }
    var modelBytes by remember { mutableLongStateOf(0L) }
    var confirmModelDelete by remember { mutableStateOf(false) }

    LaunchedEffect(transfer.busy) {
        val (present, bytes) = withContext(Dispatchers.IO) {
            val store = ModelStore(context)
            store.present() to store.usedBytes()
        }
        modelPresent = present
        modelBytes = bytes
    }

    BackHandler(onBack = onBack)

    val scrollState = rememberScrollState()
    Column(modifier = modifier.fillMaxSize().testTag("settings-screen")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = loggedClick("SettingsScreen:back", onBack),
                modifier = Modifier.testTag("settings-back"),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
            }
            Text(
                "Pengaturan",
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .scrollIndicator(scrollState)
                .verticalScroll(scrollState)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("settings-theme-card"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Tema",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    ThemeOptionRow(
                        label = "Ikuti sistem",
                        selected = themeMode == ThemeMode.SYSTEM,
                        tag = "theme-option-system",
                        onClick = { onSelectTheme(ThemeMode.SYSTEM) },
                    )
                    ThemeOptionRow(
                        label = "Terang",
                        selected = themeMode == ThemeMode.LIGHT,
                        tag = "theme-option-light",
                        onClick = { onSelectTheme(ThemeMode.LIGHT) },
                    )
                    ThemeOptionRow(
                        label = "Gelap",
                        selected = themeMode == ThemeMode.DARK,
                        tag = "theme-option-dark",
                        onClick = { onSelectTheme(ThemeMode.DARK) },
                    )
                }
            }

            if (modelPresent || modelBytes > 0L || transfer.busy || transfer.deleteError != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("settings-storage-card"),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "Penyimpanan",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    "Model AI offline",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val statusText = when (val phase = transfer) {
                                    is ModelTransferPhase.Deleting -> "Menghapus…"
                                    is ModelTransferPhase.Downloading -> "Mengunduh… ${phase.percent}%"
                                    else -> {
                                        val sizeMb = ((modelBytes + 999_999L) / 1_000_000L).coerceAtLeast(1L)
                                        "$sizeMb MB tersimpan di perangkat"
                                    }
                                }
                                Text(
                                    statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = loggedClick("SettingsScreen:deleteModel") { confirmModelDelete = true },
                                enabled = !transfer.busy && (modelPresent || modelBytes > 0L),
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.testTag("settings-delete-model"),
                            ) {
                                Text("Hapus")
                            }
                        }
                        transfer.deleteError?.let { error ->
                            Text(
                                error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            UpdateBannerCard(
                phase = updatePhase,
                onDownload = { release -> AppUpdateController.startDownload(context, release) },
                onCancel = { AppUpdateController.cancelDownload() },
                onInstall = { file -> AppUpdateController.installApk(context, file) },
                onDismiss = { tag -> AppUpdateController.dismiss(context, tag) },
                onClearError = { AppUpdateController.clearFailure() },
            )

            Surface(
                modifier = Modifier.fillMaxWidth().testTag("settings-about-card"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Tentang aplikasi",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Oh My Monev", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Versi ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = updatePhase !is AppUpdatePhase.Checking &&
                                updatePhase !is AppUpdatePhase.Downloading,
                            onClick = loggedClick("SettingsScreen:checkUpdate") {
                                AppUpdateController.checkNow(context)
                            },
                            modifier = Modifier.testTag("check-update"),
                        ) {
                            Text(
                                if (updatePhase is AppUpdatePhase.Checking) "Memeriksa…"
                                else "Cek pembaruan",
                            )
                        }
                    }
                    when (val phase = updatePhase) {
                        AppUpdatePhase.UpToDate -> Text(
                            "Sudah versi terbaru",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        is AppUpdatePhase.Failed -> if (phase.release == null) {
                            Text(
                                phase.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        else -> Unit
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        "Bukan layanan resmi Kemnaker atau MagangHub. Aplikasi ini hanya mengotomatiskan " +
                            "tindakan di akunmu sendiri. Kamu tetap bertanggung jawab atas isi laporan yang " +
                            "terkirim. Uji pengisian sebelum mengizinkan pengiriman otomatis",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (confirmModelDelete) {
        ModelActionDialog(
            delete = true,
            onDismiss = { confirmModelDelete = false },
            onConfirm = {
                confirmModelDelete = false
                ModelTransferController.startDelete(context)
            },
        )
    }
}

@Composable
private fun ThemeOptionRow(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = loggedClick("SettingsScreen:$tag", onClick),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            label,
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
