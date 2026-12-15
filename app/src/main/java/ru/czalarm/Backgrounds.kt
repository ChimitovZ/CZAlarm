package ru.czalarm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.util.AtomicFile
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal enum class Backgrounds {
    HOME, CARD, RING;

    private fun file(context: Context) = File(context.filesDir, "$name.jpg")

    fun read(context: Context): Bitmap? {
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return null
        return file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    }

    private fun decode(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize((longest - 1) / 1600 + 1)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) {
            options.inSampleSize *= 2
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Invalid image")
    }

    private fun save(context: Context, uri: Uri): Bitmap {
        val image = decode(context, uri)
        val target = AtomicFile(file(context))
        val output = target.startWrite()
        try {
            if (!image.compress(Bitmap.CompressFormat.JPEG, 90, output)) throw IOException("JPEG")
            target.finishWrite(output)
        } catch (error: Exception) {
            target.failWrite(output)
            throw error
        }
        return image
    }

    @Composable
    fun Picker(title: String) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var bitmap by remember { mutableStateOf<Bitmap?>(null) }
        var busy by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            bitmap = withContext(Dispatchers.IO) { read(context) }
            busy = false
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                busy = true
                val result = withContext(Dispatchers.IO) { runCatching { save(context, uri) } }
                result.onSuccess { bitmap = it }.onFailure {
                    Toast.makeText(context, "Не удалось сохранить картинку", Toast.LENGTH_LONG).show()
                }
                busy = false
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (this@Backgrounds == RING) Text("Картинка будет видна на заблокированном экране.",
                    style = MaterialTheme.typography.bodySmall)
                bitmap?.let {
                    Image(it.asImageBitmap(), title, Modifier.fillMaxWidth().height(116.dp)
                        .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row {
                    FilledTonalButton(enabled = !busy, onClick = { picker.launch("image/*") }) {
                        Text(if (bitmap == null) "Выбрать" else "Заменить")
                    }
                    if (bitmap != null) TextButton(enabled = !busy, onClick = {
                        if (file(context).delete()) bitmap = null
                        else Toast.makeText(context, "Не удалось убрать фон", Toast.LENGTH_SHORT).show()
                    }) { Text("Убрать") }
                }
            }
        }
    }
}

@Composable
internal fun backgroundImage(background: Backgrounds): Bitmap? {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, background) {
        value = withContext(Dispatchers.IO) { background.read(context) }
    }
    return image
}

@Composable
internal fun HomeBackground() {
    backgroundImage(Backgrounds.HOME)?.let {
        Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.26f)
    }
}
