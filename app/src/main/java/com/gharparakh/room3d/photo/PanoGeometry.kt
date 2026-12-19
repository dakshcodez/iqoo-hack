package com.gharparakh.room3d.photo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A room shape from taps on one 360-degree (equirectangular) photo and one known height. Pure
 * maths, no Android types, tested on the JVM by building a known room, computing where its corners
 * appear in the photo, and getting the room back.
 *
 * Photo coordinates: u and v are 0..1 across and down the whole equirectangular image. Longitude
 * is 0 at the image centre and grows to the right; latitude is +90 degrees at the top.
 * Room coordinates: metres, the camera stands at x = 0, z = 0; y is height above the floor.
 * A direction (lon, lat) points at (cos(lat) sin(lon), sin(lat), cos(lat) cos(lon)).
 *
 * This is geometry from the user's taps, not automatic reconstruction: wrong taps give a wrong room.
 */
object PanoGeometry {
    fun lon(u: Float): Double = (u - 0.5) * 2 * PI
    fun lat(v: Float): Double = (0.5 - v) * PI

    /** Photo point of a room point seen from a camera at height [camH]. */
    fun toPhoto(x: Double, y: Double, z: Double, camH: Double): Pair<Float, Float> {
        val dy = y - camH
        val r = sqrt(x * x + dy * dy + z * z)
        val lo = atan2(x, z)
        val la = asin(dy / r)
        return ((lo / (2 * PI) + 0.5).toFloat()) to ((0.5 - la / PI).toFloat())
    }

    /**
     * Camera height from a vertical reference of known height standing on the floor (a door, a
     * wall's full height): its top and bottom taps are on one vertical line, so
     * camH = H * tan(-latBottom) / (tan(latTop) + tan(-latBottom)).
     */
    fun cameraHeight(refHeightM: Double, topV: Float, bottomV: Float): Double {
        val tTop = tan(lat(topV))
        val tBottom = tan(-lat(bottomV))
        require(tTop > 0 && tBottom > 0) { "the reference top must be above and its bottom below the horizon" }
        return refHeightM * tBottom / (tTop + tBottom)
    }

    /** Horizontal distance to a floor point at photo row [v]. */
    fun floorDistance(camH: Double, v: Float): Double {
        val t = tan(-lat(v))
        require(t > 0) { "a floor point must be below the horizon" }
        return camH / t
    }

    /** Ceiling height from a floor point and the ceiling point straight above it (same wall line). */
    fun ceilingHeight(camH: Double, floorV: Float, ceilingV: Float): Double {
        val d = floorDistance(camH, floorV)
        val t = tan(lat(ceilingV))
        require(t > 0) { "a ceiling point must be above the horizon" }
        return camH + d * t
    }

    /** A room point on the floor (y = 0) from a floor-corner tap. */
    fun floorPoint(camH: Double, u: Float, v: Float): Pair<Double, Double> {
        val d = floorDistance(camH, v)
        val a = lon(u)
        return d * sin(a) to d * cos(a)
    }

    /** A room point on the floor straight below a ceiling-corner tap, given the ceiling height. */
    fun pointBelowCeiling(camH: Double, ceilH: Double, u: Float, v: Float): Pair<Double, Double> {
        val t = tan(lat(v))
        require(t > 0 && ceilH > camH) { "a ceiling point must be above the horizon and the ceiling above the camera" }
        val d = (ceilH - camH) / t
        val a = lon(u)
        return d * sin(a) to d * cos(a)
    }

    /** Area (m2) of a floor outline by the shoelace formula. */
    fun area(poly: List<Pair<Double, Double>>): Double =
        abs(poly.indices.sumOf { i -> val (x1, z1) = poly[i]; val (x2, z2) = poly[(i + 1) % poly.size]; x1 * z2 - x2 * z1 }) / 2

    fun perimeter(poly: List<Pair<Double, Double>>): Double = poly.indices.sumOf { i ->
        val (x1, z1) = poly[i]; val (x2, z2) = poly[(i + 1) % poly.size]
        sqrt((x2 - x1) * (x2 - x1) + (z2 - z1) * (z2 - z1))
    }

    /** Unit direction from the camera for a photo point. */
    fun direction(u: Float, v: Float): DoubleArray {
        val a = lon(u); val b = lat(v)
        return doubleArrayOf(cos(b) * sin(a), sin(b), cos(b) * cos(a))
    }
}

/** Which surface of the room a ray from the camera hit. */
enum class RoomSurface { FLOOR, WALL, CEILING }

/** A room built from a 360 photo: floor outline (metres, counter-clockwise or clockwise), ceiling, camera height. */
data class PanoRoom(
    val corners: List<Pair<Double, Double>>,
    val ceilingHeight: Double,
    val cameraHeight: Double,
) {
    val area: Double get() = PanoGeometry.area(corners)
    val perimeter: Double get() = PanoGeometry.perimeter(corners)

    /** Where a ray from the camera through photo point (u, v) meets the room, and on which surface. */
    data class Hit(val x: Double, val y: Double, val z: Double, val surface: RoomSurface, val wall: Int?)

    fun cast(u: Float, v: Float): Hit? {
        val d = PanoGeometry.direction(u, v)
        val oy = cameraHeight
        var best: Hit? = null
        var bestT = Double.MAX_VALUE
        // Floor and ceiling planes, then each wall segment.
        if (d[1] < -1e-9) {
            val t = -oy / d[1]
            if (t < bestT && inside(d[0] * t, d[2] * t)) { bestT = t; best = Hit(d[0] * t, 0.0, d[2] * t, RoomSurface.FLOOR, null) }
        }
        if (d[1] > 1e-9) {
            val t = (ceilingHeight - oy) / d[1]
            if (t < bestT && inside(d[0] * t, d[2] * t)) { bestT = t; best = Hit(d[0] * t, ceilingHeight, d[2] * t, RoomSurface.CEILING, null) }
        }
        for (i in corners.indices) {
            val (ax, az) = corners[i]
            val (bx, bz) = corners[(i + 1) % corners.size]
            // Solve camera + t*d = a + s*(b - a) in the horizontal plane.
            val ex = bx - ax; val ez = bz - az
            val den = d[0] * ez - d[2] * ex
            if (abs(den) < 1e-12) continue
            val t = (ax * ez - az * ex) / den
            val s = if (abs(ex) > abs(ez)) (d[0] * t - ax) / ex else (d[2] * t - az) / ez
            if (t <= 0 || s < 0 || s > 1) continue
            val y = oy + d[1] * t
            if (y < 0 || y > ceilingHeight) continue
            if (t < bestT) { bestT = t; best = Hit(d[0] * t, y, d[2] * t, RoomSurface.WALL, i) }
        }
        return best
    }

    /** Point-in-polygon on the floor outline (ray crossing). */
    fun inside(x: Double, z: Double): Boolean {
        var c = false
        var j = corners.size - 1
        for (i in corners.indices) {
            val (xi, zi) = corners[i]; val (xj, zj) = corners[j]
            if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) c = !c
            j = i
        }
        return c
    }
}
