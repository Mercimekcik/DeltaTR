package net.perfectdreams.butterscotch.android

import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/** Download of the border pictures ([ConsoleBorders]). Stays in front until it's done or cancelled, so nobody starts the game without them by accident. */
@Composable
fun BorderDownloadDialog() {
    val step = ConsoleBorders.step ?: return
    val context = LocalContext.current
    val downloading = step == ConsoleBorders.Step.DOWNLOADING
    val start = { ConsoleBorders.startDownload(context) }

    // Android may stop the app once the screen is off
    val view = LocalView.current
    DisposableEffect(downloading) {
        if (downloading) view.keepScreenOn = true
        onDispose { if (downloading) view.keepScreenOn = false }
    }

    AlertDialog(
        onDismissRequest = ConsoleBorders::dismiss,
        properties = DialogProperties(dismissOnBackPress = !downloading, dismissOnClickOutside = !downloading),
        title = {
            Text(
                when (step) {
                    ConsoleBorders.Step.ASK -> "Çerçeve resimleri indirilsin mi?"
                    ConsoleBorders.Step.DOWNLOADING -> "Çerçeveler indiriliyor"
                    ConsoleBorders.Step.DONE -> "Çerçeveler hazır"
                    ConsoleBorders.Step.FAILED -> "İndirilemedi"
                }
            )
        },
        text = {
            when (step) {
                ConsoleBorders.Step.ASK -> {
                    val metered = remember { context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }
                    Text(
                        "Oyun çerçevesi için ${ConsoleBorders.DOWNLOAD_MB} MB resim indirilecek. Bu yalnızca bir kez yapılır." +
                            if (metered) "\n\nŞu anda mobil veri kullanıyor olabilirsin." else ""
                    )
                }
                ConsoleBorders.Step.DOWNLOADING -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val progress = ConsoleBorders.progress
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text("%${(progress * 100).toInt()}  ·  ${(progress * ConsoleBorders.DOWNLOAD_MB).roundToInt()} / ${ConsoleBorders.DOWNLOAD_MB} MB")
                    Text(
                        "Bitene kadar uygulamadan çıkma.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ConsoleBorders.Step.DONE -> Text("Oyunu bir sonraki başlatışında çerçeve görünecek. Yeni bir oyunda ilk olarak evin bahçesinde ortaya çıkar.")
                ConsoleBorders.Step.FAILED -> Text("İnternetini ve boş alanını denetleyip tekrar dene. İndirme kaldığı yerden devam eder.")
            }
        },
        confirmButton = {
            when (step) {
                ConsoleBorders.Step.ASK -> Button(onClick = start) { Text("İndir") }
                ConsoleBorders.Step.DOWNLOADING -> TextButton(onClick = ConsoleBorders::dismiss) { Text("İptal") }
                ConsoleBorders.Step.DONE -> Button(onClick = ConsoleBorders::dismiss) { Text("Tamam") }
                ConsoleBorders.Step.FAILED -> Button(onClick = start) { Text("Tekrar Dene") }
            }
        },
        dismissButton = when (step) {
            ConsoleBorders.Step.ASK, ConsoleBorders.Step.FAILED -> ({ TextButton(onClick = ConsoleBorders::dismiss) { Text("Vazgeç") } })
            else -> null
        },
    )
}
