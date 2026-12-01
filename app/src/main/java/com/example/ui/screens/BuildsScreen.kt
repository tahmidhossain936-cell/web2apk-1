package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.BuildEntity
import com.example.ui.components.ArtifactActionRow
import com.example.ui.components.ProjectAppIcon
import com.example.ui.components.formatBytes
import com.example.ui.components.formatShortTimestamp
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun BuildsScreen(
    builds: List<BuildEntity>,
    onEditBuildProject: (String) -> Unit,
    onDeleteBuild: (BuildEntity) -> Unit,
    onSaveApk: (String, String) -> Unit,
    onSaveAab: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onInspect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    text = stringResource(R.string.label_builds),
                    style = MaterialTheme.typography.headlineMedium
                )
            }

            if (builds.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Archive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = stringResource(R.string.empty_builds_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(builds, key = { it.id }) { build ->
                    BuildArtifactCard(
                        build = build,
                        onEdit = { onEditBuildProject(build.projectId) },
                        onDelete = { onDeleteBuild(build) },
                        onSaveApk = onSaveApk,
                        onSaveAab = onSaveAab,
                        onShare = onShare,
                        onInspect = onInspect
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun BuildArtifactCard(
    build: BuildEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSaveApk: (String, String) -> Unit,
    onSaveAab: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onInspect: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_card_${build.id}")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProjectAppIcon(
                    iconColorHex = build.iconColorHex,
                    customIconPath = build.customIconPath,
                    size = 46.dp
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = build.appName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = "v${build.versionName}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = build.packageName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${formatShortTimestamp(build.createdAt)} • ${build.projectName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("edit_build_project_${build.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit project settings",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_build_${build.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete build",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (build.apkPath != null) {
                Spacer(modifier = Modifier.height(14.dp))
                ArtifactActionRow(
                    label = ".APK (${formatBytes(build.apkSizeBytes)})",
                    isApk = true,
                    onSave = { onSaveApk(build.apkPath, "${build.appName}_v${build.versionName}.apk") },
                    onShare = { onShare(build.apkPath) },
                    onInspect = { onInspect(build.apkPath) }
                )
            }

            if (build.aabPath != null) {
                Spacer(modifier = Modifier.height(10.dp))
                ArtifactActionRow(
                    label = ".AAB (${formatBytes(build.aabSizeBytes)})",
                    isApk = false,
                    onSave = { onSaveAab(build.aabPath, "${build.appName}_v${build.versionName}.aab") },
                    onShare = { onShare(build.aabPath) },
                    onInspect = { onInspect(build.aabPath) }
                )
            }
        }
    }
}
