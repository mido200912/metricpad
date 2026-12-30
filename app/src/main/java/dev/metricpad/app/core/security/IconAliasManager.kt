package dev.metricpad.app.core.security

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.metricpad.app.R

enum class LauncherIconAlias(
    val componentClassName: String,
    @StringRes val labelRes: Int,
    @DrawableRes val previewForegroundRes: Int,
    val isManifestDefault: Boolean
) {
    METRIC_PAD(
        componentClassName = "dev.metricpad.app.alias.MetricPadAlias",
        labelRes = R.string.app_name_metricpad,
        previewForegroundRes = R.drawable.ic_fg_metricpad,
        isManifestDefault = true
    ),
    UNIT_LOG(
        componentClassName = "dev.metricpad.app.alias.UnitLogAlias",
        labelRes = R.string.app_name_unitlog,
        previewForegroundRes = R.drawable.ic_fg_unitlog,
        isManifestDefault = false
    ),
    SIMPLE_TIMER(
        componentClassName = "dev.metricpad.app.alias.SimpleTimerAlias",
        labelRes = R.string.app_name_timer,
        previewForegroundRes = R.drawable.ic_fg_simpletimer,
        isManifestDefault = false
    )
}

/**
 * Safely switches between official manifest `<activity-alias>` launcher entries.
 *
 * Critical invariant: enables and verifies the target alias BEFORE disabling sibling aliases,
 * guaranteeing that at least one launcher entry always remains enabled.
 */
object IconAliasManager {

    fun getActiveAlias(context: Context): LauncherIconAlias {
        val pm = context.packageManager
        val pkg = context.packageName
        for (alias in LauncherIconAlias.entries) {
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, alias.componentClassName))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return alias
            }
        }
        // Fallback when all components are still in manifest default state.
        for (alias in LauncherIconAlias.entries) {
            val state = pm.getComponentEnabledSetting(ComponentName(pkg, alias.componentClassName))
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && alias.isManifestDefault) {
                return alias
            }
        }
        return LauncherIconAlias.METRIC_PAD
    }

    fun switchAlias(context: Context, target: LauncherIconAlias): Boolean {
        val pm = context.packageManager
        val pkg = context.packageName
        val targetComponent = ComponentName(pkg, target.componentClassName)

        // Step 1: Enable the target alias first.
        pm.setComponentEnabledSetting(
            targetComponent,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )

        // Step 2: Verify target is enabled before touching any other alias.
        val verifiedState = pm.getComponentEnabledSetting(targetComponent)
        if (verifiedState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            return false
        }

        // Step 3: Only now disable sibling aliases (never disabling target).
        for (other in LauncherIconAlias.entries) {
            if (other == target) continue
            val otherComponent = ComponentName(pkg, other.componentClassName)
            pm.setComponentEnabledSetting(
                otherComponent,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
        return true
    }
}
