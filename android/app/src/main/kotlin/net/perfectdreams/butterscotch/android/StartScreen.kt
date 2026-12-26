package net.perfectdreams.butterscotch.android

import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.perfectdreams.butterscotch.android.input.Haptics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartScreen(launcher: LauncherInfo, hasSaves: Boolean, onStart: () -> Unit, onOpenSaves: () -> Unit, onOpenSettings: () -> Unit) {
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) GameManager.importFolder(uri)
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) GameManager.importZip(uri)
    }
    // Modded or patched copies are the most common reason for the game or the patch not to work, so every pick is preceded by a warning
    var pendingPick by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pickFolder = { pendingPick = { folderPicker.launch(null) } }
    val pickZip = {
        pendingPick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
    }
    var filesSheetOpen by remember { mutableStateOf(false) }
    // Without the patch the game is in English, which looks like a bug to somebody who came for the Turkish one
    var startWarningOpen by remember { mutableStateOf(false) }
    val start = {
        if (GameManager.patching || GameManager.patch == null) startWarningOpen = true else onStart()
    }

    // Copying and downloading take minutes, and Android may stop the app once the screen is off
    val view = LocalView.current
    val busy = GameManager.task != null
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    // Hidden joke: a wolf howls once the moon in the app bar was tapped often enough
    var moonTaps by remember { mutableIntStateOf(0) }
    var howl by remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) { onDispose { howl?.release() } }
    val onMoonTap = {
        moonTaps++
        if (moonTaps >= MOON_TAPS_TO_HOWL) {
            moonTaps = 0
            howl?.release()
            howl = MediaPlayer.create(view.context, R.raw.wolf_howl)?.apply { start() }
            Haptics(view.context).howl()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                navigationIcon = {
                    // On the icon's own background, the white delta wouldn't be visible in a light theme
                    Image(
                        painterResource(R.drawable.ic_launcher_logo),
                        contentDescription = null,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colorResource(R.color.splash_background))
                            .pointerInput(Unit) { detectTapGestures { onMoonTap() } }
                            .scale(1.4f),
                    )
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.start_settings))
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        val play: @Composable () -> Unit = {
            when {
                !GameManager.ready -> CircularProgressIndicator()
                GameManager.installed -> MainButton(stringResource(R.string.start_game), Icons.Filled.PlayArrow, enabled = GameManager.canStart || GameManager.patching, onClick = start)
                busy -> Card(MenuWidth) { Box(Modifier.padding(16.dp)) { TaskProgress() } }
                else -> {
                    Text(
                        "Oynamak için kendi Deltarune kopyan gerekiyor. Bilgisayardaki oyun klasörünü (Steam'de Yönet → Yerel " +
                            "dosyalara göz at) telefonuna kopyala, sonra klasörü ya da zip'ini seç.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = MenuWidth,
                    )
                    MainButton("Klasör Seç", Icons.Filled.FolderOpen, onClick = pickFolder)
                    OutlinedButton(onClick = pickZip, modifier = MenuWidth.heightIn(min = 48.dp)) {
                        Icon(Icons.Filled.FolderZip, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Zip Seç")
                    }
                }
            }
        }
        val list: @Composable () -> Unit = {
            if (GameManager.ready) {
                if (GameManager.installed) Card(MenuWidth) { PatchItem() }
                Card(MenuWidth) {
                    if (hasSaves) MenuItem(stringResource(R.string.start_saves), "Yedekle, içe ve dışa aktar", Icons.Filled.Save, onClick = onOpenSaves)
                    if (GameManager.installed) {
                        MenuItem("Oyun Dosyaları", "Yeniden ekle ya da sil", Icons.Filled.Folder, enabled = !busy) { filesSheetOpen = true }
                    }
                    UpdateStatusItem()
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                // Side by side, a phone in landscape is too low for everything below each other
                Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    MenuColumn(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterVertically) {
                        Logo(launcher)
                        play()
                    }
                    MenuColumn(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterVertically) { list() }
                }
            } else {
                MenuColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), Alignment.Top) {
                    Logo(launcher)
                    play()
                    list()
                }
            }
        }
    }

    val error = GameManager.error
    if (error != null) {
        AlertDialog(
            onDismissRequest = GameManager::clearError,
            title = { Text("Olmadı") },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = GameManager::clearError) { Text("Tamam") } },
        )
    }

    pendingPick?.let { pick ->
        CleanGameDialog(onDismiss = { pendingPick = null }, onConfirm = { pendingPick = null; pick() })
    }

    if (startWarningOpen) {
        StartWarningDialog(onDismiss = { startWarningOpen = false }, onStart = { startWarningOpen = false; onStart() })
    }

    if (filesSheetOpen) {
        GameFilesSheet(
            onDismiss = { filesSheetOpen = false },
            onPickFolder = pickFolder,
            onPickZip = pickZip,
        )
    }
}

@Composable
private fun CleanGameDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
        title = { Text("Dur, önce bunu oku!") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Seçeceğin Deltarune tertemiz olmalı. Yani:")
                Text("•  Mod kurulu OLMAYACAK.")
                Text("•  Türkçe yama dahil hiçbir yama kurulu OLMAYACAK. Türkçe yamayı bu uygulama kendisi kuruyor.")
                Text("•  İçindeki hiçbir dosya değiştirilmiş ya da silinmiş OLMAYACAK.")
                Text("•  Oyunun EN SON sürümü olacak.")
                Text("Bunlardan birine bile uymazsan oyun ÇALIŞMAZ.", fontWeight = FontWeight.Bold)
                Text("Emin değilsen oyunu Steam'den silip yeniden indir, sonra hiçbir şeyine dokunmadan telefonuna kopyala.")
                Text("Evet, mala anlatır gibi anlatıyorum çünkü millet gerçekten mal.")
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Oyunum temiz, seç") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

/** Follows the patch while it's open: a finished download turns into the installation, and that closes it. */
@Composable
private fun StartWarningDialog(onDismiss: () -> Unit, onStart: () -> Unit) {
    val downloading = GameManager.task == GameManager.Task.DOWNLOADING
    val patching = GameManager.patching
    val done = GameManager.patch != null && !patching
    LaunchedEffect(done) { if (done) onDismiss() }
    if (done) return

    val percent = GameManager.progress?.let { " (%${(it * 100).roundToInt()})" }.orEmpty()
    val canInstall = GameManager.patchAvailable && GameManager.task == null
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Translate, contentDescription = null) },
        title = {
            Text(
                when {
                    patching -> "Türkçe yama kuruluyor"
                    downloading -> "Türkçe yama daha inmedi"
                    else -> "Türkçe yama kurulu değil"
                }
            )
        },
        text = {
            Text(
                when {
                    patching -> "Yama şu an oyuna kuruluyor$percent. Bitmeden oyuna giremezsin, biraz bekle."
                    downloading -> "Yama hâlâ iniyor$percent. Şimdi girersen oyun İngilizce açılır. Yama inmeye devam eder ve sen oyundan çıkınca kurulur."
                    canInstall -> "Şimdi girersen oyun İngilizce açılır. Türkçe oynamak için önce yamayı kur."
                    else -> "Şimdi girersen oyun İngilizce açılır. Türkçe oynamak için internete bağlan, yama ana menüden kurulur."
                },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            when {
                patching -> TextButton(onClick = onDismiss) { Text("Tamam") }
                canInstall -> TextButton(onClick = { onDismiss(); GameManager.installPatch() }) { Text("İndir ve Kur") }
                else -> TextButton(onClick = onDismiss) { Text(if (downloading) "Bekle" else "Vazgeç") }
            }
        },
        dismissButton = if (patching) null else ({ TextButton(onClick = onStart, enabled = GameManager.canStart) { Text("Yine de gir") } }),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameFilesSheet(onDismiss: () -> Unit, onPickFolder: () -> Unit, onPickZip: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = onDismiss,
            icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
            title = { Text("Oyun silinsin mi?") },
            text = {
                Text("Oyun dosyaları, Türkçe yama ve çerçeve resimleri telefondan silinir. Kayıtların kalır. Tekrar oynamak için oyunu yeniden eklemen gerekir.")
            },
            confirmButton = {
                TextButton(
                    onClick = { onDismiss(); GameManager.deleteGame() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
        )
        return
    }
    // Fully open at once, half of it would hide the last option in landscape
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Oyun Dosyaları", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
            MenuItem("Klasörden yeniden ekle", "Oyunun kurulu olduğu klasörü seç", Icons.Filled.FolderOpen) { onDismiss(); onPickFolder() }
            MenuItem("Zip'ten yeniden ekle", "Oyun klasörünün zip dosyasını seç", Icons.Filled.FolderZip) { onDismiss(); onPickZip() }
            MenuItem("Oyunu sil", "Yer açar, kayıtların kalır", Icons.Filled.Delete, danger = true) { confirmDelete = true }
        }
    }
}

@Composable
private fun Logo(launcher: LauncherInfo) {
    if (launcher.logo != null) {
        Image(
            launcher.logo,
            contentDescription = "Deltarune",
            modifier = Modifier.padding(vertical = 24.dp).widthIn(max = 400.dp).fillMaxWidth(0.85f),
            contentScale = ContentScale.FillWidth,
            // Pixel art, keep it crisp when scaled up
            filterQuality = FilterQuality.None,
        )
    } else {
        Text("Deltarune", style = MaterialTheme.typography.headlineMedium)
    }
}

private const val MOON_TAPS_TO_HOWL = 40

/** Scrolls if it has to. */
@Composable
private fun MenuColumn(modifier: Modifier, alignment: Alignment.Vertical, content: @Composable () -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, alignment),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

private val MenuWidth = Modifier.widthIn(max = 480.dp).fillMaxWidth()

@Composable
private fun MainButton(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = MenuWidth.heightIn(min = 56.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Material list item for a card or sheet, whose color shows through. */
@Composable
fun MenuItem(
    title: String,
    description: String,
    icon: ImageVector,
    enabled: Boolean = true,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else 0.38f
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = (if (danger) scheme.error else scheme.onSurface).copy(alpha = alpha),
            leadingIconColor = (if (danger) scheme.error else scheme.onSurfaceVariant).copy(alpha = alpha),
            supportingColor = scheme.onSurfaceVariant.copy(alpha = alpha),
        ),
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun TaskProgress() {
    val task = GameManager.task ?: return
    val progress = GameManager.progress
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (progress != null) "${task.label}: %${(progress * 100).roundToInt()}" else task.label,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        val small = MaterialTheme.typography.bodySmall
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        GameManager.detail?.let { Text(it, style = small, color = color) }
        if (task == GameManager.Task.PATCHING) Text("Telefonuna göre birkaç dakika sürebilir. Bitene kadar uygulamayı kapatma.", style = small, color = color)
    }
}

/** State of the Turkish patch and what can be done about it. */
@Composable
private fun PatchItem() {
    val patch = GameManager.patch
    val release = GameManager.release
    val check = GameManager.patchCheck
    if (GameManager.task != null) {
        Box(Modifier.padding(16.dp)) { TaskProgress() }
        return
    }
    val available = GameManager.patchAvailable
    ListItem(
        headlineContent = { Text("Türkçe Yama") },
        supportingContent = {
            Column {
                Text(
                    when {
                        patch != null && available ->
                            if (patch.version == release?.version) "Sürüm ${patch.version} kurulu, yeni dosyası çıktı"
                            else "Sürüm ${patch.version} kurulu, yeni sürüm çıktı: ${release?.version}"
                        patch != null -> "Sürüm ${patch.version} kurulu"
                        available -> "Sürüm ${release?.version} kurulmaya hazır"
                        check == GameManager.PatchCheck.CHECKING || check == GameManager.PatchCheck.IDLE -> "Denetleniyor…"
                        check == GameManager.PatchCheck.NO_INTERNET -> "İnternet yok, yama denetlenemedi"
                        check == GameManager.PatchCheck.FAILED -> "Yama denetlenemedi"
                        else -> "Yama şu anda GameBanana'da yok"
                    }
                )
                val credits = patch?.credits ?: release?.credits
                if (!credits.isNullOrBlank()) Text("Çeviri: $credits (GameBanana)")
            }
        },
        leadingContent = { Icon(Icons.Filled.Translate, contentDescription = null) },
        trailingContent = {
            val context = LocalContext.current
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Yama seçenekleri") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Yeni sürüm denetle") },
                        enabled = check != GameManager.PatchCheck.CHECKING,
                        onClick = { menuOpen = false; GameManager.checkPatch() },
                    )
                    DropdownMenuItem(
                        text = { Text("Yamanın sayfasını aç") },
                        onClick = { menuOpen = false; UpdateChecker.openInBrowser(context, TurkishPatch.PAGE_URL) },
                    )
                    if (patch != null) DropdownMenuItem(text = { Text("Yamayı kaldır") }, onClick = { menuOpen = false; GameManager.removePatch() })
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
    if (available) {
        FilledTonalButton(onClick = GameManager::installPatch, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(if (patch != null) "Güncelle" else "İndir ve Kur")
        }
    }
}
