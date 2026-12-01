package com.example.ui

import kotlinx.serialization.Serializable

@Serializable
object HomeRoute

@Serializable
object BuildsRoute

@Serializable
object InspectorRoute

@Serializable
data class ProjectEditorRoute(val projectId: String)

@Serializable
data class CodeEditorRoute(val projectId: String, val relativePath: String)

@Serializable
data class PublishRoute(val projectId: String)

@Serializable
object SettingsRoute

@Serializable
data class WebViewPreviewRoute(
    val projectId: String? = null,
    val directUrl: String? = null
)
