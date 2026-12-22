package hr.heartrate.ppg

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/** Mutni pregled kamere: kad je prst na ispravnoj kameri, krug postane jednoliko crven. */
@Composable
fun CameraPreview(frame: PreviewFrame?, modifier: Modifier = Modifier) {
    val image = remember(frame) {
        frame?.let {
            Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    Box(modifier.size(128.dp).clip(CircleShape).background(PulsColors.Track)) {
        if (image != null) {
            Image(
                image,
                contentDescription = "Pregled kamere",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
