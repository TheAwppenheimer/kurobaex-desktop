package kurobaex.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val cache = HashMap<String, ImageVector>()

/** Reads KurobaEx's own icon files (Android vector drawings) from the icons folder. */
fun icon(name: String): ImageVector = cache.getOrPut(name) {
    val xml = checkNotNull(Options::class.java.classLoader.getResource("icons/$name.xml")) { "No icon $name" }.readText()
    fun number(attribute: String) = Regex("""android:$attribute="([\d.]+)"""").find(xml)!!.groupValues[1].toFloat()
    val builder = ImageVector.Builder(name, 24.dp, 24.dp, number("viewportWidth"), number("viewportHeight"))
    Regex("""android:pathData="([^"]+)"""").findAll(xml).forEach {
        builder.addPath(addPathNodes(it.groupValues[1]), fill = SolidColor(Color.White))
    }
    builder.build()
}

@Composable
fun IconAction(
    name: String,
    description: String,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Icon(
        icon(name), description,
        modifier.clip(CircleShape).clickable(enabled, onClickLabel = description, onClick = onClick).padding(6.dp).size(size),
        tint = if (enabled) tint else tint.copy(alpha = 0.35f),
    )
}
