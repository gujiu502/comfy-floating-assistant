package com.gujiu.pdf.data.files

import com.gujiu.pdf.data.model.InkPoint
import com.gujiu.pdf.data.model.InkStroke
import kotlin.math.max
import kotlin.math.min

object AnnotationGeometry {
    fun intersectsEraser(stroke: InkStroke, eraserPath: List<InkPoint>, radius: Float): Boolean {
        if (stroke.points.isEmpty() || eraserPath.isEmpty()) return false
        val radiusSquared = radius * radius
        if (stroke.points.any { strokePoint ->
                eraserPath.any { eraserPoint -> distanceSquared(strokePoint, eraserPoint) <= radiusSquared }
            }
        ) return true

        for (point in stroke.points) {
            for (index in 0 until eraserPath.lastIndex) {
                if (distanceToSegmentSquared(point, eraserPath[index], eraserPath[index + 1]) <= radiusSquared) {
                    return true
                }
            }
        }
        for (point in eraserPath) {
            for (index in 0 until stroke.points.lastIndex) {
                if (distanceToSegmentSquared(point, stroke.points[index], stroke.points[index + 1]) <= radiusSquared) {
                    return true
                }
            }
        }
        for (strokeIndex in 0 until stroke.points.lastIndex) {
            for (eraserIndex in 0 until eraserPath.lastIndex) {
                if (
                    segmentsIntersect(
                        stroke.points[strokeIndex],
                        stroke.points[strokeIndex + 1],
                        eraserPath[eraserIndex],
                        eraserPath[eraserIndex + 1],
                    )
                ) return true
            }
        }
        return false
    }

    private fun segmentsIntersect(a: InkPoint, b: InkPoint, c: InkPoint, d: InkPoint): Boolean {
        fun cross(first: InkPoint, second: InkPoint, third: InkPoint): Float =
            (second.x - first.x) * (third.y - first.y) -
                (second.y - first.y) * (third.x - first.x)

        val abC = cross(a, b, c)
        val abD = cross(a, b, d)
        val cdA = cross(c, d, a)
        val cdB = cross(c, d, b)
        val boundsOverlap =
            max(min(a.x, b.x), min(c.x, d.x)) <= min(max(a.x, b.x), max(c.x, d.x)) &&
                max(min(a.y, b.y), min(c.y, d.y)) <= min(max(a.y, b.y), max(c.y, d.y))
        return boundsOverlap && abC * abD <= 0f && cdA * cdB <= 0f
    }

    private fun distanceSquared(first: InkPoint, second: InkPoint): Float {
        val dx = first.x - second.x
        val dy = first.y - second.y
        return dx * dx + dy * dy
    }

    private fun distanceToSegmentSquared(point: InkPoint, start: InkPoint, end: InkPoint): Float {
        val dx = end.x - start.x
        val dy = end.y - start.y
        if (dx == 0f && dy == 0f) return distanceSquared(point, start)
        val projection = ((point.x - start.x) * dx + (point.y - start.y) * dy) / (dx * dx + dy * dy)
        val t = max(0f, min(1f, projection))
        val closest = InkPoint(start.x + t * dx, start.y + t * dy)
        return distanceSquared(point, closest)
    }
}
