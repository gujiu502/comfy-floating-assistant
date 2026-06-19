package com.gujiu.pdf.data.files

import com.gujiu.pdf.data.model.InkPoint
import com.gujiu.pdf.data.model.InkStroke
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationGeometryTest {
    private val stroke = InkStroke(
        page = 0,
        color = 0,
        width = 0.01f,
        points = listOf(InkPoint(0.1f, 0.1f), InkPoint(0.9f, 0.9f)),
    )

    @Test
    fun eraserCrossingStrokeIntersects() {
        assertTrue(
            AnnotationGeometry.intersectsEraser(
                stroke,
                listOf(InkPoint(0.5f, 0.4f), InkPoint(0.5f, 0.6f)),
                0.02f,
            ),
        )
    }

    @Test
    fun distantEraserDoesNotIntersect() {
        assertFalse(
            AnnotationGeometry.intersectsEraser(
                stroke,
                listOf(InkPoint(0.05f, 0.9f), InkPoint(0.1f, 0.95f)),
                0.02f,
            ),
        )
    }
}
