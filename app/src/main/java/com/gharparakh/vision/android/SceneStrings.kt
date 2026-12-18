package com.gharparakh.vision.android

import androidx.annotation.StringRes
import com.gharparakh.R
import com.gharparakh.vision.RoomKind
import com.gharparakh.vision.SceneItem

/** Display name and inspection checks for each item the scene models can recognise. */
@StringRes
fun SceneItem.nameRes(): Int = when (this) {
    SceneItem.WALL -> R.string.scene_item_wall
    SceneItem.FLOOR -> R.string.scene_item_floor
    SceneItem.CEILING -> R.string.scene_item_ceiling
    SceneItem.DOOR -> R.string.scene_item_door
    SceneItem.WINDOW -> R.string.scene_item_window
    SceneItem.CABINET -> R.string.scene_item_cabinet
    SceneItem.MIRROR -> R.string.scene_item_mirror
    SceneItem.CURTAIN -> R.string.scene_item_curtain
    SceneItem.SHELF -> R.string.scene_item_shelf
    SceneItem.SINK -> R.string.scene_item_sink
    SceneItem.TOILET -> R.string.scene_item_toilet
    SceneItem.BATHTUB -> R.string.scene_item_bathtub
    SceneItem.REFRIGERATOR -> R.string.scene_item_refrigerator
    SceneItem.OVEN -> R.string.scene_item_oven
    SceneItem.MICROWAVE -> R.string.scene_item_microwave
    SceneItem.TV -> R.string.scene_item_tv
    SceneItem.PLANT -> R.string.scene_item_plant
    SceneItem.CHAIR -> R.string.scene_item_chair
    SceneItem.TABLE -> R.string.scene_item_table
    SceneItem.BED -> R.string.scene_item_bed
    SceneItem.SOFA -> R.string.scene_item_sofa
    SceneItem.BAG -> R.string.scene_item_bag
}

@StringRes
fun SceneItem.checkRes(): Int = when (this) {
    SceneItem.WALL -> R.string.scene_check_wall
    SceneItem.FLOOR -> R.string.scene_check_floor
    SceneItem.CEILING -> R.string.scene_check_ceiling
    SceneItem.DOOR -> R.string.scene_check_door
    SceneItem.WINDOW -> R.string.scene_check_window
    SceneItem.CABINET -> R.string.scene_check_cabinet
    SceneItem.MIRROR -> R.string.scene_check_mirror
    SceneItem.CURTAIN -> R.string.scene_check_curtain
    SceneItem.SHELF -> R.string.scene_check_shelf
    SceneItem.SINK -> R.string.scene_check_sink
    SceneItem.TOILET -> R.string.scene_check_toilet
    SceneItem.BATHTUB -> R.string.scene_check_bathtub
    SceneItem.REFRIGERATOR -> R.string.scene_check_refrigerator
    SceneItem.OVEN -> R.string.scene_check_oven
    SceneItem.MICROWAVE -> R.string.scene_check_microwave
    SceneItem.TV -> R.string.scene_check_tv
    SceneItem.PLANT -> R.string.scene_check_plant
    SceneItem.CHAIR -> R.string.scene_check_chair
    SceneItem.TABLE -> R.string.scene_check_table
    SceneItem.BED -> R.string.scene_check_bed
    SceneItem.SOFA -> R.string.scene_check_sofa
    SceneItem.BAG -> R.string.scene_check_bag
}

/** What to check in each room, including items the camera models cannot recognise (hob, chimney, taps, shower, railing). */
@StringRes
fun RoomKind.checklistRes(): Int = when (this) {
    RoomKind.LIVING -> R.string.room_checks_living
    RoomKind.KITCHEN -> R.string.room_checks_kitchen
    RoomKind.BEDROOM -> R.string.room_checks_bedroom
    RoomKind.BATHROOM -> R.string.room_checks_bathroom
    RoomKind.BALCONY -> R.string.room_checks_balcony
}
