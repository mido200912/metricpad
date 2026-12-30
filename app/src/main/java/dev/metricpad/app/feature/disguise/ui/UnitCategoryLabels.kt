package dev.metricpad.app.feature.disguise.ui

import androidx.annotation.StringRes
import dev.metricpad.app.R
import dev.metricpad.app.feature.disguise.domain.UnitCategory

@StringRes
fun UnitCategory.labelRes(): Int = when (this) {
    UnitCategory.LENGTH -> R.string.category_length
    UnitCategory.WEIGHT -> R.string.category_weight
    UnitCategory.TEMPERATURE -> R.string.category_temperature
    UnitCategory.AREA -> R.string.category_area
    UnitCategory.VOLUME -> R.string.category_volume
    UnitCategory.DATA_SIZE -> R.string.category_data
    UnitCategory.SPEED -> R.string.category_speed
    UnitCategory.TIME -> R.string.category_time
}
