package art.calebstew.launcher.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.search.ContactResult
import art.calebstew.launcher.search.ContactSearch
import art.calebstew.launcher.search.Contacts

/**
 * Contacts matching the query (opt-in), between app shortcuts and the web rows: a photo or
 * monogram, the name (and "Work" for a work contact), and message and call buttons when the
 * contact has a number. Tap opens the contact.
 */
internal fun LazyGridScope.contactRows(contacts: Contacts, results: List<ContactResult>, divider: Boolean) {
    if (results.isEmpty()) return
    if (divider) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "contact-divider") {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
    items(results, key = { "c:" + it.contact.work + ":" + it.contact.lookupKey }, span = { GridItemSpan(maxLineSpan) }) { result ->
        ContactResultRow(contacts, result)
    }
}

@Composable
private fun ContactResultRow(contacts: Contacts, result: ContactResult) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val contact = result.contact
    var bounds by remember { mutableStateOf<android.graphics.Rect?>(null) }
    fun toastIfFailed(ok: Boolean, message: Int) {
        if (!ok) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = stringResource(R.string.open_contact), role = Role.Button) {
                toastIfFailed(contacts.open(context, result, bounds), R.string.open_contact_failed)
            }
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.onGloballyPositioned { c ->
                val r = c.boundsInWindow()
                bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            },
        ) {
            ContactAvatar(contacts, result)
        }
        Spacer(Modifier.size(16.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
        ) {
            Text(contact.name, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (contact.work) {
                Text(stringResource(R.string.contact_work), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        result.number?.let { number ->
            IconButton(onClick = { toastIfFailed(contacts.message(context, number), R.string.message_contact_failed) }) {
                Icon(
                    painterResource(R.drawable.ic_message),
                    contentDescription = stringResource(R.string.message_contact, contact.name),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = { toastIfFailed(contacts.dial(context, number), R.string.call_contact_failed) }) {
                Icon(
                    painterResource(R.drawable.ic_call),
                    contentDescription = stringResource(R.string.call_contact, contact.name),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** The contact's photo, loaded off the main thread and cached; else a monogram or a person icon. */
@Composable
private fun ContactAvatar(contacts: Contacts, result: ContactResult) {
    val colors = MaterialTheme.colorScheme
    val contact = result.contact
    val sizePx = with(LocalDensity.current) { ContactAvatarSize.roundToPx() }
    val uri = contact.photoUri
    val photo: ImageBitmap? by produceState(uri?.let { contacts.peekPhoto(it, sizePx) }, uri, sizePx) {
        if (uri != null && value == null) value = contacts.photo(uri, sizePx)
    }
    val palette = listOf(
        colors.primaryContainer to colors.onPrimaryContainer,
        colors.secondaryContainer to colors.onSecondaryContainer,
        colors.tertiaryContainer to colors.onTertiaryContainer,
    )
    val (background, foreground) = palette[ContactSearch.colorIndex(contact.lookupKey, palette.size)]
    val monogram = remember(contact.name) { ContactSearch.monogram(contact.name) }
    Box(
        Modifier
            .size(ContactAvatarSize)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        val image = photo
        when {
            image != null -> Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(ContactAvatarSize))
            monogram != null -> Text(monogram, style = MaterialTheme.typography.titleMedium, color = foreground)
            else -> Icon(painterResource(R.drawable.ic_person), contentDescription = null, tint = foreground, modifier = Modifier.size(20.dp))
        }
    }
}

private val ContactAvatarSize = 36.dp
