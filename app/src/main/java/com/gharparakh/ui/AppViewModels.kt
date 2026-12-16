package com.gharparakh.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.App
import com.gharparakh.AppContainer

/** The app's dependency container, from any composable. */
@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as App).container

/** Builds a screen ViewModel from the container: `val vm = appViewModel { HomeViewModel(it.inspections) }`. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(key: String? = null, crossinline create: (AppContainer) -> VM): VM {
    val container = appContainer()
    return viewModel(key = key) { create(container) }
}
