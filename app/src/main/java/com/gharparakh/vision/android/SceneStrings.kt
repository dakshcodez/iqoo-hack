package com.gharparakh.vision.android

import androidx.annotation.StringRes
import com.gharparakh.R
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
    SceneItem.FURNITURE -> R.string.scene_item_furniture
    SceneItem.PLANT -> R.string.scene_item_plant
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
    SceneItem.FURNITURE -> R.string.scene_check_furniture
    SceneItem.PLANT -> R.string.scene_check_plant
}
