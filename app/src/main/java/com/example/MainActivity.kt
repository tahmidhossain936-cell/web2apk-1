package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.model.ProjectEntity
import com.example.ui.BuildsRoute
import com.example.ui.CodeEditorRoute
import com.example.ui.HomeRoute
import com.example.ui.InspectorRoute
import com.example.ui.ProjectEditorRoute
import com.example.ui.PublishRoute
import com.example.ui.SettingsRoute
import com.example.ui.Web2ApkViewModel
import com.example.ui.WebViewPreviewRoute
import com.example.ui.components.BuildCompleteDialog
import com.example.ui.components.CreateProjectDialog
import com.example.ui.screens.BuildsScreen
import com.example.ui.screens.CodeEditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.ProjectEditorScreen
import com.example.ui.screens.PublishScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WebViewPreviewScreen
import com.example.ui.theme.Web2ApkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Web2ApkApp()
        }
    }
}

@Composable
fun Web2ApkApp(vm: Web2ApkViewModel = viewModel()) {
    val darkMode by vm.darkMode.collectAsStateWithLifecycle()
    val projects by vm.projects.collectAsStateWithLifecycle()
    val builds by vm.builds.collectAsStateWithLifecycle()
    val buildCount by vm.buildCount.collectAsStateWithLifecycle()
    val defaultExportFormat by vm.defaultExportFormat.collectAsStateWithLifecycle()
    val signingFingerprint by vm.signingFingerprint.collectAsStateWithLifecycle()
    val urlCheckState by vm.urlCheckState.collectAsStateWithLifecycle()
    val isBuilding by vm.isBuilding.collectAsStateWithLifecycle()
    val latestBuildResult by vm.latestBuildResult.collectAsStateWithLifecycle()
    val projectFiles by vm.projectFiles.collectAsStateWithLifecycle()
    val inspectionResult by vm.inspectionResult.collectAsStateWithLifecycle()
    val isInspecting by vm.isInspecting.collectAsStateWithLifecycle()
    val toastMessage by vm.toastMessage.collectAsStateWithLifecycle()

    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var pendingSaveSourcePath by remember { mutableStateOf<String?>(null) }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
        onResult = { uri ->
            val src = pendingSaveSourcePath
            pendingSaveSourcePath = null
            if (uri != null && src != null) vm.saveArtifactToUri(src, uri)
        }
    )
    val saveAabLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
        onResult = { uri ->
            val src = pendingSaveSourcePath
            pendingSaveSourcePath = null
            if (uri != null && src != null) vm.saveArtifactToUri(src, uri)
        }
    )

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMessage) {
        toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearToast()
        }
    }

    Web2ApkTheme(darkTheme = darkMode) {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = backStackEntry?.destination

        val isTopLevel = currentDestination?.let { dest ->
            dest.hasRoute<HomeRoute>() ||
                dest.hasRoute<BuildsRoute>() ||
                dest.hasRoute<InspectorRoute>()
        } ?: true

        if (showCreateProjectDialog) {
            CreateProjectDialog(
                onDismiss = { showCreateProjectDialog = false },
                onCreate = { name, template, colorHex, customIconUri, importedUris ->
                    showCreateProjectDialog = false
                    vm.createProject(name, template, colorHex, customIconUri, importedUris) { newId ->
                        navController.navigate(ProjectEditorRoute(newId))
                    }
                }
            )
        }

        latestBuildResult?.let { result ->
            BuildCompleteDialog(
                build = result,
                onSaveApk = { path, suggestedName ->
                    pendingSaveSourcePath = path
                    saveApkLauncher.launch(suggestedName)
                },
                onSaveAab = { path, suggestedName ->
                    pendingSaveSourcePath = path
                    saveAabLauncher.launch(suggestedName)
                },
                onShare = { path -> vm.shareArtifact(path) },
                onInspect = { path ->
                    vm.dismissBuildComplete()
                    vm.inspectArtifactPath(path)
                    navController.navigate(InspectorRoute) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                onDismiss = { vm.dismissBuildComplete() }
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (isTopLevel && !useRail) {
                        NavigationBar(windowInsets = WindowInsets.navigationBars) {
                            NavigationBarItem(
                                selected = currentDestination?.hasRoute<HomeRoute>() == true,
                                onClick = {
                                    navController.navigate(HomeRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (currentDestination?.hasRoute<HomeRoute>() == true) Icons.Filled.Home else Icons.Outlined.Home,
                                        contentDescription = stringResource(R.string.nav_home)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_home)) },
                                modifier = Modifier.testTag("nav_home")
                            )
                            NavigationBarItem(
                                selected = currentDestination?.hasRoute<BuildsRoute>() == true,
                                onClick = {
                                    navController.navigate(BuildsRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (buildCount > 0) {
                                                Badge { Text(buildCount.toString()) }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (currentDestination?.hasRoute<BuildsRoute>() == true) Icons.Filled.Archive else Icons.Outlined.Archive,
                                            contentDescription = stringResource(R.string.nav_builds)
                                        )
                                    }
                                },
                                label = { Text(stringResource(R.string.nav_builds)) },
                                modifier = Modifier.testTag("nav_builds")
                            )
                            NavigationBarItem(
                                selected = currentDestination?.hasRoute<InspectorRoute>() == true,
                                onClick = {
                                    navController.navigate(InspectorRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (currentDestination?.hasRoute<InspectorRoute>() == true) Icons.Filled.Shield else Icons.Outlined.Shield,
                                        contentDescription = stringResource(R.string.nav_inspector)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_inspector)) },
                                modifier = Modifier.testTag("nav_inspector")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isTopLevel && useRail) {
                        NavigationRail {
                            NavigationRailItem(
                                selected = currentDestination?.hasRoute<HomeRoute>() == true,
                                onClick = {
                                    navController.navigate(HomeRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(Icons.Filled.Home, contentDescription = stringResource(R.string.nav_home)) },
                                label = { Text(stringResource(R.string.nav_home)) }
                            )
                            NavigationRailItem(
                                selected = currentDestination?.hasRoute<BuildsRoute>() == true,
                                onClick = {
                                    navController.navigate(BuildsRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    BadgedBox(
                                        badge = { if (buildCount > 0) Badge { Text(buildCount.toString()) } }
                                    ) {
                                        Icon(Icons.Filled.Archive, contentDescription = stringResource(R.string.nav_builds))
                                    }
                                },
                                label = { Text(stringResource(R.string.nav_builds)) }
                            )
                            NavigationRailItem(
                                selected = currentDestination?.hasRoute<InspectorRoute>() == true,
                                onClick = {
                                    navController.navigate(InspectorRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(Icons.Filled.Shield, contentDescription = stringResource(R.string.nav_inspector)) },
                                label = { Text(stringResource(R.string.nav_inspector)) }
                            )
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute
                        ) {
                            composable<HomeRoute> {
                                HomeScreen(
                                    projects = projects,
                                    urlCheckState = urlCheckState,
                                    isBuilding = isBuilding,
                                    onOpenCreateDialog = { showCreateProjectDialog = true },
                                    onOpenSettings = { navController.navigate(SettingsRoute) },
                                    onCheckUrl = { url -> vm.checkUrl(url) },
                                    onPreviewUrl = { url ->
                                        if (url.isNotBlank()) {
                                            val normalized = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
                                            navController.navigate(WebViewPreviewRoute(directUrl = normalized))
                                        } else {
                                            vm.showToast("Enter a URL to preview")
                                        }
                                    },
                                    onBuildUrl = { url, snapshot -> vm.buildUrlProject(url, snapshot) },
                                    onOpenProject = { id -> navController.navigate(ProjectEditorRoute(id)) },
                                    onDeleteProject = { project -> vm.deleteProject(project) },
                                    onOpenAllProjects = {}
                                )
                            }

                            composable<BuildsRoute> {
                                BuildsScreen(
                                    builds = builds,
                                    onEditBuildProject = { projectId ->
                                        navController.navigate(PublishRoute(projectId))
                                    },
                                    onDeleteBuild = { build -> vm.deleteBuild(build) },
                                    onSaveApk = { path, name ->
                                        pendingSaveSourcePath = path
                                        saveApkLauncher.launch(name)
                                    },
                                    onSaveAab = { path, name ->
                                        pendingSaveSourcePath = path
                                        saveAabLauncher.launch(name)
                                    },
                                    onShare = { path -> vm.shareArtifact(path) },
                                    onInspect = { path ->
                                        vm.inspectArtifactPath(path)
                                        navController.navigate(InspectorRoute) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                )
                            }

                            composable<InspectorRoute> {
                                InspectorScreen(
                                    signingFingerprint = signingFingerprint,
                                    inspectionResult = inspectionResult,
                                    isInspecting = isInspecting,
                                    onRotateKey = { vm.rotateSigningKey() },
                                    onInspectUri = { uri -> vm.inspectPackageUri(uri) }
                                )
                            }

                            composable<ProjectEditorRoute> { entry ->
                                val route = entry.toRoute<ProjectEditorRoute>()
                                val project by vm.observeProject(route.projectId)
                                    .collectAsStateWithLifecycle(initialValue = null)

                                ProjectEditorScreen(
                                    project = project,
                                    files = projectFiles,
                                    onLoadFiles = { vm.loadProjectFiles(route.projectId) },
                                    onClose = { navController.popBackStack() },
                                    onOpenPublish = { navController.navigate(PublishRoute(route.projectId)) },
                                    onPreviewProject = {
                                        navController.navigate(WebViewPreviewRoute(projectId = route.projectId))
                                    },
                                    onCreateFile = { fileName -> vm.createNewFile(route.projectId, fileName) },
                                    onImportFiles = { uris -> vm.importFilesIntoProject(route.projectId, uris) },
                                    onOpenCodeFile = { file ->
                                        if (file.isEditableText) {
                                            navController.navigate(CodeEditorRoute(route.projectId, file.relativePath))
                                        } else {
                                            vm.showToast("${file.name} (${file.category.label})")
                                        }
                                    },
                                    onSetHomepage = { rel -> vm.setHomepage(route.projectId, rel) },
                                    onDeleteFile = { rel -> vm.deleteFileFromProject(route.projectId, rel) }
                                )
                            }

                            composable<CodeEditorRoute> { entry ->
                                val route = entry.toRoute<CodeEditorRoute>()
                                CodeEditorScreen(
                                    relativePath = route.relativePath,
                                    loadContent = { vm.readCodeFile(route.projectId, route.relativePath) },
                                    onSave = { text -> vm.saveCodeFile(route.projectId, route.relativePath, text) },
                                    onPreview = { text ->
                                        vm.saveCodeFile(route.projectId, route.relativePath, text) {
                                            navController.navigate(WebViewPreviewRoute(projectId = route.projectId))
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<PublishRoute> { entry ->
                                val route = entry.toRoute<PublishRoute>()
                                val project by vm.observeProject(route.projectId)
                                    .collectAsStateWithLifecycle(initialValue = null)

                                PublishScreen(
                                    project = project,
                                    isBuilding = isBuilding,
                                    onBack = { navController.popBackStack() },
                                    onPreview = { updated ->
                                        vm.updateProject(updated)
                                        navController.navigate(WebViewPreviewRoute(projectId = route.projectId))
                                    },
                                    onPickCustomIcon = { uri -> vm.updateCustomIcon(route.projectId, uri) },
                                    onSaveChanges = { updated -> vm.updateProject(updated) },
                                    onBuild = { updated -> vm.buildProject(updated) }
                                )
                            }

                            composable<SettingsRoute> {
                                SettingsScreen(
                                    darkMode = darkMode,
                                    defaultExportFormat = defaultExportFormat,
                                    signingFingerprint = signingFingerprint,
                                    onToggleDarkMode = { vm.setDarkMode(it) },
                                    onClearCache = { vm.clearCache() },
                                    onSelectDefaultFormat = { vm.setDefaultExportFormat(it) },
                                    onRotateKey = { vm.rotateSigningKey() },
                                    onOpenInspector = {
                                        navController.navigate(InspectorRoute) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<WebViewPreviewRoute> { entry ->
                                val route = entry.toRoute<WebViewPreviewRoute>()
                                var loadedProject by remember { mutableStateOf<ProjectEntity?>(null) }
                                var loadedDone by remember { mutableStateOf(route.projectId == null) }

                                LaunchedEffect(route.projectId) {
                                    if (route.projectId != null) {
                                        loadedProject = vm.getProjectOnce(route.projectId)
                                    }
                                    loadedDone = true
                                }

                                if (loadedDone) {
                                    val startUrl = route.directUrl
                                        ?: loadedProject?.let { vm.getStartUrlForPreview(it) }
                                        ?: "about:blank"
                                    val title = loadedProject?.appName
                                        ?: route.directUrl
                                        ?: "Preview"

                                    WebViewPreviewScreen(
                                        title = title,
                                        startUrl = startUrl,
                                        project = loadedProject,
                                        onBack = { navController.popBackStack() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
