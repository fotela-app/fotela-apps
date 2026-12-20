package app.fotela.android.ui.family

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fotela.android.R
import app.fotela.android.ui.Icons
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.Encoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// A link that lets somebody in: whoever has it can use it. It is shown, sent and copied by the
// person, and never written to the phone's storage, its saved state or a log.

/** The white edge a reader needs around the code, in squares. */
private const val QUIET = 4

/** [text] as a QR code drawn on this phone, black on white also in the dark: cameras read it best so. */
@Composable
fun LinkCode(text: String, size: Dp, modifier: Modifier = Modifier) {
    val code by produceState<ByteMatrix?>(null, text) {
        value = withContext(Dispatchers.Default) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
    }
    val name = stringResource(R.string.link_code)
    Canvas(modifier.size(size).clip(RoundedCornerShape(12.dp)).background(Color.White).semantics { contentDescription = name; role = Role.Image }) {
        val matrix = code ?: return@Canvas
        val across = matrix.width + 2 * QUIET
        // Whole pixels: squares with blurred edges are hard to read.
        val square = (this.size.minDimension / across).toInt().coerceAtLeast(1).toFloat()
        val edge = ((this.size.minDimension - square * across) / 2).toInt() + QUIET * square
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix.get(x, y).toInt() == 1) drawRect(Color.Black, Offset(edge + x * square, edge + y * square), Size(square, square))
        }
    }
}

/** Send and copy, and [onLarge] where the code is shown small. */
@Composable
fun LinkButtons(link: String, modifier: Modifier = Modifier, onLarge: (() -> Unit)? = null) {
    val context = LocalContext.current
    var copied by remember(link) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    Row(modifier, Arrangement.spacedBy(20.dp)) {
        FilledIconButton({ send(context, link) }, Modifier.size(56.dp)) { Icon(Icons.Share, stringResource(R.string.link_send)) }
        FilledTonalIconButton({ copy(context, link); copied = true }, Modifier.size(56.dp)) {
            Icon(if (copied) Icons.Check else Icons.Copy, stringResource(if (copied) R.string.link_copied else R.string.link_copy))
        }
        if (onLarge != null) FilledTonalIconButton(onLarge, Modifier.size(56.dp)) { Icon(Icons.Large, stringResource(R.string.link_large)) }
    }
}

private fun send(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
    context.startActivity(Intent.createChooser(send, null))
}

private fun copy(context: Context, link: String) {
    val clip = ClipData.newPlainText("", link)
    // Android then does not show it on the screen as it is copied.
    if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
