package dev.shelt33r.pulsedsp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.ui.theme.LocalStrings
import dev.shelt33r.pulsedsp.ui.theme.LocalScreenBackdropActive
import dev.shelt33r.pulsedsp.ui.theme.PulseTheme

@Composable
fun LibraryFoldersScreen(
    library: LibraryManager,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenFolder: (treeUri: String?, displayName: String) -> Unit,
    onOpenFolderPicker: () -> Unit
) {
    val s = LocalStrings.current
    val folders by library.folders.collectAsStateWithLifecycle()
    val tracks by library.tracks.collectAsStateWithLifecycle()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val countsByTree = remember(tracks) {
        tracks.groupingBy { it.parentTreeUri }.eachCount()
    }
    val importedCount = countsByTree[null] ?: 0

    val screenBg = if (LocalScreenBackdropActive.current) Color.Transparent else PulseTheme.Background
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 62.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (folders.isEmpty() && importedCount == 0) {
                item(key = "empty_folders", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(PulseTheme.CardSurface)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Folder,
                            contentDescription = null,
                            tint = PulseTheme.Accent,
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = s.noFoldersTitle,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = s.noFoldersDesc,
                            fontSize = 14.sp,
                            color = PulseTheme.SecondaryText,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = onOpenFolderPicker,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = PulseTheme.Accent)
                        ) {
                            Text(s.addFolderAction, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                item(key = "folders_list") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(PulseTheme.CardSurface)
                    ) {
                        folders.forEachIndexed { index, folder ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = PulseTheme.DividerColor,
                                    modifier = Modifier.padding(start = 52.dp)
                                )
                            }
                            val count = countsByTree[folder.treeUri] ?: 0
                            val onFolderClick = remember(folder.treeUri, folder.displayName, onOpenFolder) {
                                { onOpenFolder(folder.treeUri, folder.displayName) }
                            }
                            val onRemoveClick = remember(folder.treeUri, library) {
                                { library.removeMusicFolder(folder.treeUri) }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onFolderClick)
                                    .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = PulseTheme.Accent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.displayName,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = s.tracksCountShort(count),
                                        fontSize = 13.sp,
                                        color = PulseTheme.SecondaryText
                                    )
                                }
                                IconButton(
                                    onClick = onRemoveClick,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = s.remove,
                                        tint = PulseTheme.TertiaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = PulseTheme.TertiaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (importedCount > 0) {
                            if (folders.isNotEmpty()) {
                                HorizontalDivider(
                                    color = PulseTheme.DividerColor,
                                    modifier = Modifier.padding(start = 52.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenFolder(null, s.internalFolderName) }
                                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = PulseTheme.Accent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = s.internalFolderName,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = s.tracksCountShort(importedCount),
                                        fontSize = 13.sp,
                                        color = PulseTheme.SecondaryText
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = PulseTheme.TertiaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Top floating nav bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = statusBarTop + 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = s.back, tint = Color.White)
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = s.folders,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Spacer(modifier = Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onOpenFolderPicker),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.CreateNewFolder, contentDescription = s.addFolderAction, tint = PulseTheme.Accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}
