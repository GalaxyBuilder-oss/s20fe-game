package com.s20fe.neondrift

import android.graphics.Color

enum class TileType(
    val label: String,
    val cost: Int,
    val incomePerTick: Int,
    val popDelta: Int,
    val topColor: Int,
    val leftColor: Int,
    val rightColor: Int,
    val height: Float
) {
    EMPTY("Rumput", 0, 0, 0, Color.rgb(34, 85, 58), Color.rgb(24, 62, 42), Color.rgb(18, 48, 32), 0f),
    POND("Danau", 0, 0, 0, Color.rgb(20, 110, 180), Color.rgb(15, 85, 145), Color.rgb(10, 65, 115), -6f),
    ROAD("Jalan", 10, 0, 0, Color.rgb(75, 80, 90), Color.rgb(55, 60, 68), Color.rgb(45, 48, 55), 3f),
    HOUSE("Rumah", 50, 8, 5, Color.rgb(235, 165, 65), Color.rgb(185, 120, 40), Color.rgb(145, 90, 28), 32f),
    SHOP("Toko", 120, 22, 2, Color.rgb(60, 190, 235), Color.rgb(35, 140, 185), Color.rgb(25, 105, 145), 48f),
    FACTORY("Pabrik", 250, 50, -3, Color.rgb(215, 75, 95), Color.rgb(165, 48, 65), Color.rgb(130, 35, 50), 62f),
    PARK("Taman", 35, 2, 3, Color.rgb(65, 210, 120), Color.rgb(42, 155, 85), Color.rgb(30, 120, 65), 14f)
}

enum class ToolMode(val label: String, val tileType: TileType? = null) {
    HOUSE("Rumah", TileType.HOUSE),
    ROAD("Jalan", TileType.ROAD),
    SHOP("Toko", TileType.SHOP),
    FACTORY("Pabrik", TileType.FACTORY),
    PARK("Taman", TileType.PARK),
    BULLDOZE("Hapus", null)
}

data class GridTile(
    val x: Int,
    val y: Int,
    var type: TileType = TileType.EMPTY,
    var buildAnim: Float = 1f // 0 -> 1 animasi tumbuh saat dibangun
)

data class Car(
    var gx: Float,
    var gy: Float,
    var targetX: Int,
    var targetY: Int,
    var speed: Float,
    val color: Int
)

data class Npc(
    var gx: Float,
    var gy: Float,
    var targetX: Float,
    var targetY: Float,
    var speed: Float,
    val color: Int
)
