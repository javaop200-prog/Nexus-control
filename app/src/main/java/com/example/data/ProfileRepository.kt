package com.example.data

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import com.example.model.ControlProfile
import com.example.model.ControlType
import com.example.model.MouseKeyCodes
import com.example.model.OverlayControl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

class ProfileRepository(
    private val dao: ProfileDao,
    private val appContext: Context? = null
) {

    val profilesFlow: Flow<List<ControlProfile>> = dao.observeAll().map { entities ->
        entities.mapNotNull { entity ->
            ProfileJsonSerializer.fromJson(entity.payloadJson)
                .getOrNull()
                ?.copy(
                    id = entity.id,
                    name = entity.name,
                    description = entity.description,
                    isBuiltIn = entity.isBuiltIn,
                    updatedAt = entity.updatedAt
                )
                ?.let(::sanitizeProfileBindings)
        }
    }.flowOn(Dispatchers.Default)

    suspend fun ensureSeeded() {
        if (dao.count() == 0) {
            val starters = StarterProfiles.all().map { it.toEntity() }
            dao.upsertAll(starters)
        }
    }

    suspend fun saveProfile(profile: ControlProfile): ControlProfile {
        val updated = sanitizeProfileBindings(profile).copy(updatedAt = System.currentTimeMillis())
        dao.upsert(updated.toEntity())
        return updated
    }

    suspend fun createProfile(name: String, copyFrom: ControlProfile? = null): ControlProfile {
        val cleanName = name.trim().ifEmpty { "Custom Profile" }
        val newProfile = ControlProfile(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            description = copyFrom?.description?.ifEmpty { "Custom HUD layout" } ?: "Custom HUD layout",
            isBuiltIn = false,
            updatedAt = System.currentTimeMillis(),
            controls = copyFrom?.controls?.map { ctrl ->
                ctrl.copy(
                    id = UUID.randomUUID().toString(),
                    children = ctrl.children.map { child -> child.copy(id = UUID.randomUUID().toString()) }
                )
            } ?: emptyList()
        )
        dao.upsert(newProfile.toEntity())
        return newProfile
    }

    suspend fun deleteProfile(profileId: String): Boolean {
        if (dao.count() <= 1) return false
        dao.deleteById(profileId)
        return true
    }

    suspend fun getProfileById(profileId: String): ControlProfile? {
        val entity = dao.getById(profileId) ?: return null
        return ProfileJsonSerializer.fromJson(entity.payloadJson)
            .getOrNull()
            ?.copy(
                id = entity.id,
                name = entity.name,
                description = entity.description,
                isBuiltIn = entity.isBuiltIn,
                updatedAt = entity.updatedAt
            )
            ?.let(::sanitizeProfileBindings)
    }

    suspend fun importFromJson(rawJson: String, suggestedName: String? = null): Result<ControlProfile> {
        val (landW, landH, density) = resolveLandscapeMetrics()
        return ProfileJsonSerializer.fromJson(
            rawJson = rawJson,
            suggestedName = suggestedName,
            targetLandscapeWidthDp = landW,
            targetLandscapeHeightDp = landH,
            deviceDensity = density
        ).mapCatching { parsed ->
            val uniqueProfile = sanitizeProfileBindings(parsed).copy(
                id = UUID.randomUUID().toString(),
                isBuiltIn = false,
                updatedAt = System.currentTimeMillis()
            )
            dao.upsert(uniqueProfile.toEntity())
            uniqueProfile
        }
    }

    private fun sanitizeProfileBindings(profile: ControlProfile): ControlProfile {
        return profile.copy(controls = profile.controls.map(::sanitizeControl))
    }

    private fun sanitizeControl(ctrl: OverlayControl): OverlayControl {
        val fixedChildren = if (ctrl.children.isEmpty()) ctrl.children else ctrl.children.map(::sanitizeControl)
        if (ctrl.type != ControlType.BUTTON && ctrl.type != ControlType.MACRO) {
            return if (fixedChildren === ctrl.children) ctrl else ctrl.copy(children = fixedChildren)
        }
        // Only auto-repair single-action buttons mistakenly bound to TOGGLE_VIRTUAL_CURSOR or KEY_NONE
        if (ctrl.isMacroEnabled() || (ctrl.keyCode != MouseKeyCodes.TOGGLE_VIRTUAL_CURSOR && ctrl.keyCode != MouseKeyCodes.KEY_NONE)) {
            return if (fixedChildren === ctrl.children) ctrl else ctrl.copy(children = fixedChildren)
        }
        val upper = ctrl.name.trim().uppercase(Locale.US)
        val repairedCode = when {
            upper == "PRI" || upper == "LMB" || upper == "LB" || upper == "ATK" ||
                upper.contains("ATTACK") || upper == "LEFT CLICK" || upper == "LEFT" ||
                upper == "HIT" || upper == "MINE" || upper == "BREAK" -> MouseKeyCodes.MOUSE_LMB
            upper == "SEC" || upper == "RMB" || upper == "RB" || upper == "USE" || upper == "PLACE" ||
                upper == "RIGHT CLICK" || upper == "RIGHT" -> MouseKeyCodes.MOUSE_RMB
            else -> ctrl.keyCode
        }
        return if (repairedCode != ctrl.keyCode || fixedChildren !== ctrl.children) {
            ctrl.copy(keyCode = repairedCode, children = fixedChildren)
        } else {
            ctrl
        }
    }

    private fun resolveLandscapeMetrics(): Triple<Float, Float, Float> {
        val ctx = appContext ?: return Triple(850f, 393f, 2.75f)
        val dm = ctx.resources.displayMetrics
        val density = dm.density.coerceIn(1.0f, 4.5f)
        val (pxW, pxH) = runCatching {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.currentWindowMetrics.bounds
                Pair(b.width(), b.height())
            } else if (wm != null) {
                val real = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(real)
                Pair(real.widthPixels, real.heightPixels)
            } else {
                Pair(dm.widthPixels, dm.heightPixels)
            }
        }.getOrDefault(Pair(dm.widthPixels, dm.heightPixels))

        val wDp = pxW / density
        val hDp = pxH / density
        val landW = max(wDp, hDp).coerceIn(480f, 1600f)
        val landH = min(wDp, hDp).coerceIn(280f, 1000f)
        return Triple(landW, landH, density)
    }

    fun exportToJson(profile: ControlProfile): String {
        return ProfileJsonSerializer.toJson(profile)
    }

    private fun ControlProfile.toEntity(): ProfileEntity {
        return ProfileEntity(
            id = id,
            name = name,
            description = description,
            isBuiltIn = isBuiltIn,
            updatedAt = updatedAt,
            payloadJson = ProfileJsonSerializer.toJson(this)
        )
    }
}
