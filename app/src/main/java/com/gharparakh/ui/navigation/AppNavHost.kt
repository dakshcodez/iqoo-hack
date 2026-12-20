package com.gharparakh.ui.navigation

import com.gharparakh.room3d.photo.android.PhotoRoomScreen
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.gharparakh.fixture.android.FixtureCheckScreen
import com.gharparakh.promise.android.PromiseCheckScreen
import com.gharparakh.audit.AuditScreen
import com.gharparakh.geo.MeasureScreen
import com.gharparakh.inspect.FindingScreen
import com.gharparakh.inspect.FloorPlanScreen
import com.gharparakh.inspect.NewInspectionScreen
import com.gharparakh.inspect.ReviewScreen
import com.gharparakh.inspect.RoomHubScreen
import com.gharparakh.report.SignShareScreen
import com.gharparakh.report.VerifierScreen
import com.gharparakh.room3d.Room3dFeature
import com.gharparakh.room3d.android.Room3dScreen
import com.gharparakh.roomtag.RoomTagScanScreen
import com.gharparakh.roomtag.RoomTagSheetScreen
import com.gharparakh.tap.TapScreen
import com.gharparakh.ui.home.AboutScreen
import com.gharparakh.ui.home.HomeScreen
import com.gharparakh.livescan.LiveScanScreen
import com.gharparakh.vision.VisionScreen
import com.gharparakh.voice.VoiceScreen
import kotlinx.serialization.Serializable

/** Saved-state key the room tag screen uses to hand the chosen room back to the room hub. */
private const val CHOSEN_ROOM_KEY = "chosenRoomId"

// Type-safe routes. Module screens take (inspectionId, roomId) so they can attach findings.
@Serializable object HomeRoute
@Serializable object NewInspectionRoute
@Serializable data class RoomHubRoute(val inspectionId: String)
@Serializable data class RoomTagScanRoute(val inspectionId: String)
@Serializable data class RoomTagSheetRoute(val inspectionId: String)
@Serializable data class TapRoute(val inspectionId: String, val roomId: String)
@Serializable data class VisionRoute(val inspectionId: String, val roomId: String)
@Serializable data class MeasureRoute(val inspectionId: String, val roomId: String)
@Serializable data class VoiceRoute(val inspectionId: String, val roomId: String)
@Serializable data class LiveScanRoute(val inspectionId: String, val roomId: String)
/** Final-round 3D room capture (preview, behind [Room3dFeature]). */
@Serializable data class Room3dRoute(val inspectionId: String, val roomId: String)
@Serializable data class PhotoRoomRoute(val inspectionId: String, val roomId: String)
@Serializable data class PromiseCheckRoute(val inspectionId: String)
@Serializable data class FixtureCheckRoute(val inspectionId: String, val roomId: String)
@Serializable data class FindingRoute(val inspectionId: String, val findingId: String)
/** [placeFindingId]: open to place that finding's pin; null to view the plan. */
@Serializable data class FloorPlanRoute(val inspectionId: String, val placeFindingId: String? = null)
@Serializable data class ReviewRoute(val inspectionId: String)
@Serializable data class SignShareRoute(val inspectionId: String)
/** [uri] is a report file to open straight away, or null to show the file picker. */
@Serializable data class VerifierRoute(val uri: String? = null)
@Serializable object AuditRoute
@Serializable object AboutRoute

@Composable
fun AppNavHost(incomingReport: MutableStateFlow<Uri?>) {
    val nav = rememberNavController()
    // Never pop the start screen: a fast double tap on Back (or a key repeat) fires twice during the
    // exit animation, and the second pop emptied the stack and left a blank screen on the Galaxy F34.
    val back: () -> Unit = { if (nav.previousBackStackEntry != null) nav.popBackStack() }

    // A .gpr file opened from another app goes straight to the Verifier.
    val incoming by incomingReport.collectAsStateWithLifecycle()
    LaunchedEffect(incoming) {
        val uri = incoming ?: return@LaunchedEffect
        incomingReport.value = null
        nav.navigate(VerifierRoute(uri.toString()))
    }

    NavHost(navController = nav, startDestination = HomeRoute) {
        composable<HomeRoute> {
            HomeScreen(
                onNewInspection = { nav.navigate(NewInspectionRoute) },
                onOpenInspection = { nav.navigate(RoomHubRoute(it)) },
                onVerify = { nav.navigate(VerifierRoute()) },
                onAudit = { nav.navigate(AuditRoute) },
                onAbout = { nav.navigate(AboutRoute) },
                onTileScan = { id, room -> nav.navigate(TapRoute(id, room)) },
                onPromiseCheck = { id -> nav.navigate(PromiseCheckRoute(id)) },
                onFixtureCheck = { id, room -> nav.navigate(FixtureCheckRoute(id, room)) },
                onReport = { id -> nav.navigate(ReviewRoute(id)) },
            )
        }
        composable<NewInspectionRoute> {
            NewInspectionScreen(
                onBack = back,
                onStarted = { id ->
                    nav.navigate(RoomHubRoute(id)) { popUpTo(HomeRoute) }
                },
            )
        }
        composable<RoomHubRoute> { entry ->
            val inspectionId = entry.toRoute<RoomHubRoute>().inspectionId
            val chosenRoomId by entry.savedStateHandle.getStateFlow<String?>(CHOSEN_ROOM_KEY, null).collectAsStateWithLifecycle()
            RoomHubScreen(
                inspectionId = inspectionId,
                chosenRoomId = chosenRoomId,
                onChosenRoomHandled = { entry.savedStateHandle[CHOSEN_ROOM_KEY] = null },
                onBack = back,
                onScanRoomTag = { nav.navigate(RoomTagScanRoute(inspectionId)) },
                onTap = { roomId -> nav.navigate(TapRoute(inspectionId, roomId)) },
                onVision = { roomId -> nav.navigate(VisionRoute(inspectionId, roomId)) },
                onMeasure = { roomId -> nav.navigate(MeasureRoute(inspectionId, roomId)) },
                onVoice = { roomId -> nav.navigate(VoiceRoute(inspectionId, roomId)) },
                onLiveScan = { roomId -> nav.navigate(LiveScanRoute(inspectionId, roomId)) },
                onPhotoRoom = { roomId -> nav.navigate(PhotoRoomRoute(inspectionId, roomId)) },
                onPromiseCheck = { nav.navigate(PromiseCheckRoute(inspectionId)) },
                onFixtureCheck = { roomId -> nav.navigate(FixtureCheckRoute(inspectionId, roomId)) },
                onOpenFinding = { findingId -> nav.navigate(FindingRoute(inspectionId, findingId)) },
                onFloorPlan = { nav.navigate(FloorPlanRoute(inspectionId)) },
                onFinish = { nav.navigate(ReviewRoute(inspectionId)) },
                onRoom3d = if (Room3dFeature.enabled) { roomId -> nav.navigate(Room3dRoute(inspectionId, roomId)) } else null,
                onDeleted = { nav.popBackStack(HomeRoute, inclusive = false) },
            )
        }
        composable<RoomTagScanRoute> { e ->
            val inspectionId = e.toRoute<RoomTagScanRoute>().inspectionId
            RoomTagScanScreen(
                inspectionId = inspectionId,
                onBack = back,
                onRoomChosen = { roomId ->
                    nav.previousBackStackEntry?.savedStateHandle?.set(CHOSEN_ROOM_KEY, roomId)
                    back()
                },
                onOpenSheet = { nav.navigate(RoomTagSheetRoute(inspectionId)) },
            )
        }
        composable<RoomTagSheetRoute> { e -> RoomTagSheetScreen(e.toRoute<RoomTagSheetRoute>().inspectionId, back) }
        composable<TapRoute> { e -> e.toRoute<TapRoute>().let { TapScreen(it.inspectionId, it.roomId, back) } }
        composable<VisionRoute> { e -> e.toRoute<VisionRoute>().let { VisionScreen(it.inspectionId, it.roomId, back) } }
        composable<MeasureRoute> { e -> e.toRoute<MeasureRoute>().let { MeasureScreen(it.inspectionId, it.roomId, back) } }
        composable<VoiceRoute> { e -> e.toRoute<VoiceRoute>().let { VoiceScreen(it.inspectionId, it.roomId, back) } }
        composable<LiveScanRoute> { e -> e.toRoute<LiveScanRoute>().let { LiveScanScreen(it.inspectionId, it.roomId, back) } }
        composable<Room3dRoute> { e ->
            e.toRoute<Room3dRoute>().let { r ->
                Room3dScreen(r.inspectionId, r.roomId, back, onOpenFinding = { id -> nav.navigate(FindingRoute(r.inspectionId, id)) })
            }
        }
        composable<PromiseCheckRoute> { e -> PromiseCheckScreen(e.toRoute<PromiseCheckRoute>().inspectionId, back) }
        composable<FixtureCheckRoute> { e ->
            e.toRoute<FixtureCheckRoute>().let { FixtureCheckScreen(it.inspectionId, initialRoomId = it.roomId, onBack = back) }
        }
        composable<PhotoRoomRoute> { e -> e.toRoute<PhotoRoomRoute>().let { PhotoRoomScreen(it.inspectionId, it.roomId, back) } }
        composable<FindingRoute> { e ->
            e.toRoute<FindingRoute>().let { r ->
                FindingScreen(r.inspectionId, r.findingId, back, onPlaceOnPlan = { nav.navigate(FloorPlanRoute(r.inspectionId, r.findingId)) })
            }
        }
        composable<FloorPlanRoute> { e ->
            e.toRoute<FloorPlanRoute>().let { r ->
                FloorPlanScreen(
                    inspectionId = r.inspectionId,
                    placeFindingId = r.placeFindingId,
                    onBack = back,
                    onOpenFinding = { id -> nav.navigate(FindingRoute(r.inspectionId, id)) },
                )
            }
        }
        composable<ReviewRoute> { e ->
            val inspectionId = e.toRoute<ReviewRoute>().inspectionId
            ReviewScreen(
                inspectionId = inspectionId,
                onBack = back,
                onOpenFinding = { findingId -> nav.navigate(FindingRoute(inspectionId, findingId)) },
                onContinue = { nav.navigate(SignShareRoute(inspectionId)) },
            )
        }
        composable<SignShareRoute> { e ->
            SignShareScreen(
                inspectionId = e.toRoute<SignShareRoute>().inspectionId,
                onBack = back,
                onVerify = { uri -> nav.navigate(VerifierRoute(uri)) },
            )
        }
        composable<VerifierRoute> { e -> VerifierScreen(e.toRoute<VerifierRoute>().uri, back) }
        composable<AuditRoute> { AuditScreen(back) }
        composable<AboutRoute> { AboutScreen(back) }
    }
}
