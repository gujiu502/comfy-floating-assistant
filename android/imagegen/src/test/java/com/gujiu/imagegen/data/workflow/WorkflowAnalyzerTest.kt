package com.gujiu.imagegen.data.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowAnalyzerTest {
    @Test
    fun apiWorkflow_classifiesTextToImage() {
        val template = WorkflowAnalyzer.analyze("workflows/txt.json", apiWorkflow(imageNodes = 0), null)

        assertEquals(WorkflowMode.TEXT_TO_IMAGE, template.summary.mode)
        assertEquals(0, template.summary.imageCount)
        assertTrue(template.summary.runnable)
        assertEquals("6", template.summary.promptSlot?.nodeId)
    }

    @Test
    fun apiWorkflow_classifiesOneTwoAndThreeImages() {
        assertEquals(WorkflowMode.IMAGE_TO_IMAGE, WorkflowAnalyzer.analyze("one.json", apiWorkflow(1), null).summary.mode)
        assertEquals(WorkflowMode.MULTI_IMAGE, WorkflowAnalyzer.analyze("two.json", apiWorkflow(2), null).summary.mode)
        val three = WorkflowAnalyzer.analyze("three.json", apiWorkflow(3), null)

        assertEquals(WorkflowMode.MULTI_IMAGE, three.summary.mode)
        assertEquals(3, three.summary.imageCount)
        assertEquals(1, three.summary.requiredImageCount)
        assertEquals(
            listOf(true, false, false),
            three.summary.imageSlots.map { it.required },
        )
        assertTrue(three.summary.runnable)
    }

    @Test
    fun apiWorkflow_overThreeImagesIsNotRunnable() {
        val template = WorkflowAnalyzer.analyze("four.json", apiWorkflow(4), null)

        assertFalse(template.summary.runnable)
        assertEquals("首版最多支持 3 张输入图", template.summary.message)
    }

    @Test
    fun patchWorkflow_updatesPromptAndImagesWithoutMutatingTemplate() {
        val template = WorkflowAnalyzer.analyze("img.json", apiWorkflow(2), null)
        val patched = WorkflowAnalyzer.patchWorkflow(template, "new prompt", listOf("a.png", "b.png"))

        assertEquals("new prompt", patched.getAsJsonObject("6").getAsJsonObject("inputs").get("text").asString)
        assertEquals("a.png", patched.getAsJsonObject("20").getAsJsonObject("inputs").get("image").asString)
        assertEquals("b.png", patched.getAsJsonObject("21").getAsJsonObject("inputs").get("image").asString)
        assertEquals("old prompt", template.apiWorkflow?.getAsJsonObject("6")?.getAsJsonObject("inputs")?.get("text")?.asString)
        assertEquals("placeholder_0.png", template.apiWorkflow?.getAsJsonObject("20")?.getAsJsonObject("inputs")?.get("image")?.asString)
    }

    @Test
    fun patchWorkflow_updatesAllPositivePromptNodes() {
        val template = WorkflowAnalyzer.analyze("prompts.json", multiPromptWorkflow(), null)
        val patched = WorkflowAnalyzer.patchWorkflow(template, "blue hair", emptyList())

        assertEquals("blue hair", patched.getAsJsonObject("6").getAsJsonObject("inputs").get("text").asString)
        assertEquals("blue hair", patched.getAsJsonObject("8").getAsJsonObject("inputs").get("prompt").asString)
        assertEquals("bad", patched.getAsJsonObject("7").getAsJsonObject("inputs").get("text").asString)
    }

    @Test
    fun patchWorkflow_turboModeCapsSamplerSteps() {
        val template = WorkflowAnalyzer.analyze("turbo.json", turboWorkflow(), null)
        val patched = WorkflowAnalyzer.patchWorkflow(
            template = template,
            prompt = "fast prompt",
            uploadedImageNames = emptyList(),
            options = RunOptions(turboMode = true),
        )

        assertEquals(8, patched.getAsJsonObject("30").getAsJsonObject("inputs").get("steps").asInt)
        assertEquals(8, patched.getAsJsonObject("31").getAsJsonObject("inputs").get("steps").asInt)
        assertEquals(8, patched.getAsJsonObject("32").getAsJsonObject("inputs").get("value").asInt)
        assertEquals(40, patched.getAsJsonObject("33").getAsJsonObject("inputs").get("value").asInt)
        assertEquals(8, patched.getAsJsonObject("35").getAsJsonObject("inputs").get("value").asInt)
        assertEquals(8, patched.getAsJsonObject("36").getAsJsonObject("inputs").get("num_steps").asInt)
    }

    @Test
    fun qwenImageEditPromptNode_usesPromptInputName() {
        val template = WorkflowAnalyzer.analyze("image_firered_image_edit1_1.json", qwenImageEditWorkflow(), null)

        assertTrue(template.summary.runnable)
        assertEquals(WorkflowMode.MULTI_IMAGE, template.summary.mode)
        assertEquals(PromptSlot("192:187", "prompt"), template.summary.promptSlot)
        assertEquals(
            listOf(
                ImageSlot("143", "image"),
                ImageSlot("192:187", "image2", required = false, patchMode = ImageSlotPatchMode.IMAGE_CONNECTION),
                ImageSlot("192:187", "image3", required = false, patchMode = ImageSlotPatchMode.IMAGE_CONNECTION),
            ),
            template.summary.imageSlots,
        )

        val patched = WorkflowAnalyzer.patchWorkflow(
            template,
            "replace the sky with fire",
            listOf("input.png", null, "style.png"),
        )
        assertEquals(
            "replace the sky with fire",
            patched.getAsJsonObject("192:187").getAsJsonObject("inputs").get("prompt").asString,
        )
        assertEquals(
            "",
            patched.getAsJsonObject("192:188").getAsJsonObject("inputs").get("prompt").asString,
        )
        assertEquals(
            "input.png",
            patched.getAsJsonObject("143").getAsJsonObject("inputs").get("image").asString,
        )
        val image2 = patched.getAsJsonObject("192:187").getAsJsonObject("inputs").getAsJsonArray("image2")
        assertEquals("__imagegen_2_192_187_image2", image2[0].asString)
        assertEquals(
            "input.png",
            patched.getAsJsonObject("__imagegen_2_192_187_image2").getAsJsonObject("inputs").get("image").asString,
        )
        val image3 = patched.getAsJsonObject("192:187").getAsJsonObject("inputs").getAsJsonArray("image3")
        assertEquals("__imagegen_3_192_187_image3", image3[0].asString)
        assertEquals(
            "style.png",
            patched.getAsJsonObject("__imagegen_3_192_187_image3").getAsJsonObject("inputs").get("image").asString,
        )
    }

    @Test
    fun saveFormat_convertsWhenObjectInfoIsAvailable() {
        val template = WorkflowAnalyzer.analyze("saved.json", saveWorkflow(), objectInfo())

        assertNotNull(template.apiWorkflow)
        assertTrue(template.summary.runnable)
        assertEquals(WorkflowMode.IMAGE_TO_IMAGE, template.summary.mode)
        assertFalse(template.apiWorkflow?.has("99") == true)
        assertEquals("hello", template.apiWorkflow?.getAsJsonObject("1")?.getAsJsonObject("inputs")?.get("text")?.asString)
        assertEquals("input.png", template.apiWorkflow?.getAsJsonObject("2")?.getAsJsonObject("inputs")?.get("image")?.asString)
    }

    @Test
    fun saveFormat_ignoresDisabledNodesBeforePromptDetection() {
        val template = WorkflowAnalyzer.analyze("disabled.json", disabledSaveWorkflow(), objectInfo())

        assertTrue(template.summary.runnable)
        assertEquals(PromptSlot("1", "text"), template.summary.promptSlot)
        assertFalse(template.apiWorkflow?.has("10") == true)
        assertFalse(template.apiWorkflow?.has("20") == true)
    }

    @Test
    fun saveFormat_expandsEmbeddedSubgraphPromptAndImageInputs() {
        val template = WorkflowAnalyzer.analyze("subgraph.json", subgraphWorkflow(), objectInfo())

        assertTrue(template.summary.runnable)
        assertEquals(WorkflowMode.IMAGE_TO_IMAGE, template.summary.mode)
        assertEquals(PromptSlot("5:6", "text"), template.summary.promptSlot)
        assertEquals(listOf(ImageSlot("1", "image")), template.summary.imageSlots)
        assertEquals(
            "old subgraph prompt",
            template.apiWorkflow?.getAsJsonObject("5:6")?.getAsJsonObject("inputs")?.get("text")?.asString,
        )

        val patched = WorkflowAnalyzer.patchWorkflow(template, "new subgraph prompt", listOf("picked.png"))
        assertEquals(
            "new subgraph prompt",
            patched.getAsJsonObject("5:6").getAsJsonObject("inputs").get("text").asString,
        )
        assertEquals(
            "picked.png",
            patched.getAsJsonObject("1").getAsJsonObject("inputs").get("image").asString,
        )
        assertEquals(
            "5:8",
            patched.getAsJsonObject("9").getAsJsonObject("inputs").getAsJsonArray("images")[0].asString,
        )
    }

    @Test
    fun saveFormat_withoutObjectInfoRequiresApiExport() {
        val template = WorkflowAnalyzer.analyze("saved.json", saveWorkflow(), null)

        assertNull(template.apiWorkflow)
        assertFalse(template.summary.runnable)
        assertEquals("需要手动导出 API 格式", template.summary.message)
    }

    private fun apiWorkflow(imageNodes: Int) = WorkflowAnalyzer.parseJsonObject(
        buildString {
            append(
                """
                {
                  "6": {
                    "inputs": {"text": "old prompt", "clip": ["4", 1]},
                    "class_type": "CLIPTextEncode",
                    "_meta": {"title": "Positive prompt"}
                  },
                  "7": {
                    "inputs": {"text": "bad", "clip": ["4", 1]},
                    "class_type": "CLIPTextEncode",
                    "_meta": {"title": "Negative prompt"}
                  }
                """.trimIndent(),
            )
            repeat(imageNodes) { index ->
                append(
                    """,
                      "${20 + index}": {
                        "inputs": {"image": "placeholder_$index.png"},
                        "class_type": "LoadImage",
                        "_meta": {"title": "Load Image ${index + 1}"}
                      }
                    """.trimIndent(),
                )
            }
            append("}")
        },
    )

    private fun multiPromptWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "6": {
            "inputs": {"text": "old prompt", "clip": ["4", 1]},
            "class_type": "CLIPTextEncode",
            "_meta": {"title": "Positive prompt"}
          },
          "7": {
            "inputs": {"text": "bad", "clip": ["4", 1]},
            "class_type": "CLIPTextEncode",
            "_meta": {"title": "Negative prompt"}
          },
          "8": {
            "inputs": {"prompt": "old edit prompt", "clip": ["4", 1]},
            "class_type": "TextEncodeQwenImageEditPlus",
            "_meta": {"title": "TextEncodeQwenImageEditPlus (Positive)"}
          }
        }
        """.trimIndent(),
    )

    private fun turboWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "6": {
            "inputs": {"text": "old prompt", "clip": ["4", 1]},
            "class_type": "CLIPTextEncode",
            "_meta": {"title": "Positive prompt"}
          },
          "30": {
            "inputs": {"steps": 20, "cfg": 7},
            "class_type": "KSampler",
            "_meta": {"title": "KSampler"}
          },
          "31": {
            "inputs": {"steps": 20},
            "class_type": "Flux2Scheduler",
            "_meta": {"title": "Flux2Scheduler"}
          },
          "32": {
            "inputs": {"value": 40},
            "class_type": "PrimitiveInt",
            "_meta": {"title": "Int Steps"}
          },
          "33": {
            "inputs": {"value": 40},
            "class_type": "PrimitiveInt",
            "_meta": {"title": "Width"}
          },
          "34": {
            "inputs": {"steps": ["35", 0]},
            "class_type": "KSampler",
            "_meta": {"title": "Connected KSampler"}
          },
          "35": {
            "inputs": {"value": 40},
            "class_type": "PrimitiveInt",
            "_meta": {"title": "Int (Steps)"}
          },
          "36": {
            "inputs": {"num_steps": 24},
            "class_type": "CustomSampler",
            "_meta": {"title": "Custom Sampler"}
          }
        }
        """.trimIndent(),
    )

    private fun saveWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "nodes": [
            {
              "id": 1,
              "type": "CLIPTextEncode",
              "title": "Positive prompt",
              "inputs": [],
              "widgets_values": ["hello"]
            },
            {
              "id": 99,
              "type": "MarkdownNote",
              "title": "Note",
              "inputs": [],
              "outputs": [],
              "widgets_values": ["read me"]
            },
            {
              "id": 2,
              "type": "LoadImage",
              "title": "Load Image",
              "inputs": [],
              "widgets_values": ["input.png", "image"]
            }
          ],
          "links": []
        }
        """.trimIndent(),
    )

    private fun disabledSaveWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "nodes": [
            {
              "id": 10,
              "type": "CLIPTextEncode",
              "mode": 4,
              "title": "Positive prompt disabled",
              "inputs": [],
              "widgets_values": ["disabled prompt"]
            },
            {
              "id": 20,
              "type": "LoadImage",
              "mode": 2,
              "title": "Disabled image",
              "inputs": [],
              "widgets_values": ["disabled.png", "image"]
            },
            {
              "id": 1,
              "type": "CLIPTextEncode",
              "title": "Positive prompt",
              "inputs": [],
              "widgets_values": ["enabled prompt"]
            }
          ],
          "links": []
        }
        """.trimIndent(),
    )

    private fun subgraphWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "nodes": [
            {
              "id": 1,
              "type": "LoadImage",
              "inputs": [],
              "widgets_values": ["input.png", "image"]
            },
            {
              "id": 5,
              "type": "subgraph-1",
              "inputs": [
                {"name": "image", "type": "IMAGE", "link": 10},
                {"label": "prompt", "name": "text", "type": "STRING", "widget": {"name": "text"}, "link": null}
              ],
              "outputs": [
                {"name": "IMAGE", "type": "IMAGE", "links": [11]}
              ],
              "widgets_values": []
            },
            {
              "id": 9,
              "type": "SaveImage",
              "inputs": [
                {"name": "images", "type": "IMAGE", "link": 11}
              ],
              "widgets_values": ["output"]
            }
          ],
          "links": [
            [10, 1, 0, 5, 0, "IMAGE"],
            [11, 5, 0, 9, 0, "IMAGE"]
          ],
          "definitions": {
            "subgraphs": [
              {
                "id": "subgraph-1",
                "inputs": [
                  {"name": "image", "type": "IMAGE", "linkIds": [20]},
                  {"label": "prompt", "name": "text", "type": "STRING", "linkIds": [21]}
                ],
                "outputs": [
                  {"name": "IMAGE", "type": "IMAGE", "linkIds": [22]}
                ],
                "nodes": [
                  {
                    "id": 6,
                    "type": "CLIPTextEncode",
                    "title": "CLIP Text Encode (Positive Prompt)",
                    "inputs": [
                      {"name": "text", "type": "STRING", "widget": {"name": "text"}, "link": 21}
                    ],
                    "widgets_values": ["old subgraph prompt"]
                  },
                  {
                    "id": 8,
                    "type": "ImageScale",
                    "inputs": [
                      {"name": "image", "type": "IMAGE", "link": 20}
                    ],
                    "widgets_values": []
                  }
                ],
                "links": [
                  {"id": 20, "origin_id": -10, "origin_slot": 0, "target_id": 8, "target_slot": 0, "type": "IMAGE"},
                  {"id": 21, "origin_id": -10, "origin_slot": 1, "target_id": 6, "target_slot": 0, "type": "STRING"},
                  {"id": 22, "origin_id": 8, "origin_slot": 0, "target_id": -20, "target_slot": 0, "type": "IMAGE"}
                ]
              }
            ]
          }
        }
        """.trimIndent(),
    )

    private fun qwenImageEditWorkflow() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "9": {
            "inputs": {
              "filename_prefix": "Firered_image_edit_1.1",
              "images": ["192:190", 0]
            },
            "class_type": "SaveImage"
          },
          "143": {
            "inputs": {
              "image": "placeholder.jpg"
            },
            "class_type": "LoadImage",
            "_meta": {"title": "Load Image"}
          },
          "192:187": {
            "inputs": {
              "prompt": "old edit prompt",
              "clip": ["192:182", 0],
              "vae": ["192:181", 0],
              "image1": ["192:191", 0]
            },
            "class_type": "TextEncodeQwenImageEditPlus",
            "_meta": {"title": "TextEncodeQwenImageEditPlus (Positive)"}
          },
          "192:188": {
            "inputs": {
              "prompt": "",
              "clip": ["192:182", 0],
              "vae": ["192:181", 0],
              "image1": ["192:191", 0]
            },
            "class_type": "TextEncodeQwenImageEditPlus",
            "_meta": {"title": "TextEncodeQwenImageEditPlus"}
          },
          "192:189": {
            "inputs": {
              "positive": ["192:187", 0],
              "negative": ["192:188", 0]
            },
            "class_type": "KSampler",
            "_meta": {"title": "KSampler"}
          }
        }
        """.trimIndent(),
    )

    private fun objectInfo() = WorkflowAnalyzer.parseJsonObject(
        """
        {
          "CLIPTextEncode": {
            "input": {
              "required": {
                "text": ["STRING", {}],
                "clip": ["CLIP", {}]
              }
            }
          },
          "LoadImage": {
            "input": {
              "required": {
                "image": [["input.png"], {"image_upload": true}],
                "upload": ["IMAGEUPLOAD", {}]
              }
            }
          }
        }
        """.trimIndent(),
    )
}
