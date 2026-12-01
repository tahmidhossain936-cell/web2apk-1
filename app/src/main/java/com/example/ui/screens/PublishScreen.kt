package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ProjectStorageManager
import com.example.data.model.ExportFormat
import com.example.data.model.ProjectEntity
import com.example.data.model.ScreenRotation
import com.example.ui.components.ColorPickerDialog
import com.example.ui.components.ExportFormatSelector
import com.example.ui.components.ProjectAppIcon
import com.example.ui.components.parseHexColor
import com.example.ui.theme.IconPresetColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublishScreen(
    project: ProjectEntity?,
    isBuilding: Boolean,
    onBack: () -> Unit,
    onPreview: (ProjectEntity) -> Unit,
    onPickCustomIcon: (Uri) -> Unit,
    onSaveChanges: (ProjectEntity) -> Unit,
    onBuild: (ProjectEntity) -> Unit
) {
    if (project == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    var draft by remember(project.id) { mutableStateOf(project) }
    LaunchedEffect(project.customIconPath) {
        if (project.customIconPath != draft.customIconPath) {
            draft = draft.copy(customIconPath = project.customIconPath)
        }
    }

    var versionCodeStr by remember(project.id) { mutableStateOf(project.versionCode.toString()) }
    var showColorPicker by remember { mutableStateOf(false) }
    var rotationMenuExpanded by remember { mutableStateOf(false) }

    val iconPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> if (uri != null) onPickCustomIcon(uri) }
    )

    if (showColorPicker) {
        ColorPickerDialog(
            initialHex = draft.titleBarColorHex,
            onDismiss = { showColorPicker = false },
            onColorSelected = { hex ->
                draft = draft.copy(titleBarColorHex = hex)
                onSaveChanges(draft)
                showColorPicker = false
            }
        )
    }

    val selectedRotation = runCatching { ScreenRotation.valueOf(draft.screenRotation) }
        .getOrDefault(ScreenRotation.AUTO_ROTATE)
    val selectedExportFormat = runCatching { ExportFormat.valueOf(draft.exportFormat) }
        .getOrDefault(ExportFormat.APK_AND_AAB)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = {
                            onSaveChanges(draft)
                            onBack()
                        },
                        modifier = Modifier.testTag("publish_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.label_publish),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = draft.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            onSaveChanges(draft)
                            onPreview(draft)
                        },
                        modifier = Modifier.testTag("publish_preview_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Preview app configuration",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Button(
                        onClick = {
                            val code = versionCodeStr.toIntOrNull()?.coerceAtLeast(1) ?: 1
                            onBuild(draft.copy(versionCode = code))
                        },
                        enabled = !isBuilding,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier
                            .widthIn(max = 640.dp)
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("publish_build_button")
                    ) {
                        if (isBuilding) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Compiling APK & AAB...")
                        } else {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_build),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Card 1: App Identity
                item {
                    PublishSectionCard {
                        PublishField(
                            label = "Application Name",
                            value = draft.appName,
                            onValueChange = { draft = draft.copy(appName = it) },
                            tag = "publish_app_name"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        PublishField(
                            label = "Package Name",
                            value = draft.packageName,
                            onValueChange = { draft = draft.copy(packageName = it) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val seg = ProjectStorageManager.sanitizePackageSegment(draft.appName)
                                        draft = draft.copy(packageName = "com.mycompany.$seg")
                                    },
                                    modifier = Modifier.testTag("publish_regen_package")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoFixHigh,
                                        contentDescription = "Auto-generate package name",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            tag = "publish_package_name"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        PublishField(
                            label = "Version Name",
                            value = draft.versionName,
                            onValueChange = { draft = draft.copy(versionName = it) },
                            tag = "publish_version_name"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        PublishField(
                            label = "Version Code",
                            value = versionCodeStr,
                            onValueChange = { v ->
                                versionCodeStr = v.filter { it.isDigit() }
                                versionCodeStr.toIntOrNull()?.let { c ->
                                    draft = draft.copy(versionCode = c)
                                }
                            },
                            keyboardType = KeyboardType.Number,
                            tag = "publish_version_code"
                        )
                    }
                }

                // Card 2: Appearance & Launch
                item {
                    PublishSectionCard {
                        PublishField(
                            label = "Title Bar Color",
                            value = draft.titleBarColorHex.removePrefix("#"),
                            onValueChange = { hex ->
                                val cleaned = hex.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.take(6)
                                draft = draft.copy(titleBarColorHex = "#$cleaned")
                            },
                            prefix = "#",
                            trailingIcon = {
                                IconButton(
                                    onClick = { showColorPicker = true },
                                    modifier = Modifier.testTag("publish_pick_title_color")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Palette,
                                        contentDescription = "Pick Title Bar Color",
                                        tint = parseHexColor(draft.titleBarColorHex, MaterialTheme.colorScheme.primary)
                                    )
                                }
                            },
                            tag = "publish_title_color"
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Box {
                            OutlinedTextField(
                                value = selectedRotation.label,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Screen Rotation") },
                                trailingIcon = {
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Select rotation")
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { rotationMenuExpanded = true }
                                    .testTag("publish_rotation_field")
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { rotationMenuExpanded = true }
                            )
                            DropdownMenu(
                                expanded = rotationMenuExpanded,
                                onDismissRequest = { rotationMenuExpanded = false }
                            ) {
                                ScreenRotation.entries.forEach { rot ->
                                    DropdownMenuItem(
                                        text = { Text(rot.label) },
                                        onClick = {
                                            draft = draft.copy(screenRotation = rot.name)
                                            rotationMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        PublishField(
                            label = "Homepage",
                            value = draft.homepage,
                            onValueChange = { draft = draft.copy(homepage = it) },
                            tag = "publish_homepage"
                        )
                    }
                }

                // Card 3: App Icon
                item {
                    PublishSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "App Icon",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            IconButton(
                                onClick = {
                                    iconPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.testTag("publish_custom_icon_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddPhotoAlternate,
                                    contentDescription = "Choose custom icon image",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            ProjectAppIcon(
                                iconColorHex = draft.iconColorHex,
                                customIconPath = draft.customIconPath,
                                size = 76.dp
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            IconPresetColors.forEach { hex ->
                                val isChosen = draft.customIconPath == null && draft.iconColorHex.equals(hex, true)
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(parseHexColor(hex))
                                        .then(
                                            if (isChosen) {
                                                Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            } else Modifier
                                        )
                                        .clickable {
                                            draft = draft.copy(iconColorHex = hex, customIconPath = null)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isChosen) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected icon color",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Card 4: Export Format
                item {
                    PublishSectionCard {
                        Text(
                            text = "Export Format",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        ExportFormatSelector(
                            selected = selectedExportFormat,
                            onSelect = { draft = draft.copy(exportFormat = it.name) }
                        )
                    }
                }

                // Card 5: More Options (all 10 switches)
                item {
                    PublishSectionCard {
                        Text(
                            text = "More Options",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OptionSwitchRow("Fullscreen Mode", draft.fullscreenMode) {
                            draft = draft.copy(fullscreenMode = it)
                        }
                        OptionSwitchRow("Hide Title Bar", draft.hideTitleBar) {
                            draft = draft.copy(hideTitleBar = it)
                        }
                        OptionSwitchRow("Allow Long Press", draft.allowLongPress) {
                            draft = draft.copy(allowLongPress = it)
                        }
                        OptionSwitchRow("Show Loading UI", draft.showLoadingUi) {
                            draft = draft.copy(showLoadingUi = it)
                        }
                        OptionSwitchRow("Allow Zoom", draft.allowZoom) {
                            draft = draft.copy(allowZoom = it)
                        }
                        OptionSwitchRow("PC Mode", draft.pcMode) {
                            draft = draft.copy(pcMode = it)
                        }
                        OptionSwitchRow("Media Autoplay", draft.mediaAutoplay) {
                            draft = draft.copy(mediaAutoplay = it)
                        }
                        OptionSwitchRow("Swipe to Refresh", draft.swipeToRefresh) {
                            draft = draft.copy(swipeToRefresh = it)
                        }
                        OptionSwitchRow("External Links in Browser", draft.externalLinksInBrowser) {
                            draft = draft.copy(externalLinksInBrowser = it)
                        }
                        OptionSwitchRow("Enable JavaScript", draft.enableJavaScript) {
                            draft = draft.copy(enableJavaScript = it)
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun PublishSectionCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun PublishField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    prefix: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailingIcon: @Composable (() -> Unit)? = null,
    tag: String
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        prefix = prefix?.let { p -> { Text(p) } },
        trailingIcon = trailingIcon,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
    )
}

@Composable
private fun OptionSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
