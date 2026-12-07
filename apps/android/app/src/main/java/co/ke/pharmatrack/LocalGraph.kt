package co.ke.pharmatrack

import androidx.compose.runtime.staticCompositionLocalOf
import co.ke.pharmatrack.AppGraph

/** The app graph for deep composables that don't take it as a parameter. */
val LocalGraph = staticCompositionLocalOf<AppGraph> { error("No AppGraph provided") }
