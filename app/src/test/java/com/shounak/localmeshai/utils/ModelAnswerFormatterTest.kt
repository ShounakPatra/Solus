package com.shounak.localmeshai.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelAnswerFormatterTest {
    @Test
    fun decodesScreenshotPoemNewlinesBeforeMarkdownWithoutLeavingLetterN() {
        val source = """\n\n**A silent glide**\n\n**The engine hums low,**\n**A rhythmic beat, a steady flow.**"""
        val text = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.Text>().joinToString("") { it.text }

        assertEquals("\n\nA silent glide\n\nThe engine hums low,\nA rhythmic beat, a steady flow.", text)
        assertEquals(text, ModelAnswerFormatter.parse(source, isStreaming = true)
            .filterIsInstance<ModelAnswerSegment.Text>().joinToString("") { it.text })
    }

    @Test
    fun preservesLiteralNewlineExamplesInCode() {
        val source = "Use `\\n**bold**` literally.\n```text\n\\n**bold**\n```"
        val normalized = ModelAnswerFormatter.normalizeEscapedModelText(source)
        assertEquals(source, normalized)
        val code = ModelAnswerFormatter.parse(source).filterIsInstance<ModelAnswerSegment.Code>().single()
        assertEquals("\\n**bold**", code.code)
    }

    @Test
    fun streamingRendersClosedFormulaAndPreservesUnfinishedTail() {
        val source = "First: \\[\\frac{1}{2}\\] Next: \\[\\frac{3}{"
        val segments = ModelAnswerFormatter.parse(source, isStreaming = true)
        assertEquals("\\frac{1}{2}", segments.filterIsInstance<ModelAnswerSegment.DisplayMath>().single().latex)
        assertTrue((segments.last() as ModelAnswerSegment.Text).text.endsWith("\\[\\frac{3}{"))
        assertEquals(2, ModelAnswerFormatter.parse(source + "4}\\]", isStreaming = true)
            .filterIsInstance<ModelAnswerSegment.DisplayMath>().size)
    }

    @Test
    fun streamingIncompleteCodeRetainsItsLatexSource() {
        val source = "```latex\n\\frac{1}{2}"
        assertEquals(source, (ModelAnswerFormatter.parse(source, isStreaming = true).single() as ModelAnswerSegment.Text).text)
    }

    @Test
    fun rendersEachDelimiterOnlyWhenItsClosingTokenArrives() {
        val formulas = listOf(
            "\\[\\frac{1}{2}\\]", "$$\\frac{1}{2}$$",
            "\\(\\frac{1}{2}\\)", "$" + "\\frac{1}{2}$"
        )
        formulas.forEach { formula ->
            for (length in 1 until formula.length) {
                assertFalse("Unexpected formula at prefix $length of $formula",
                    ModelAnswerFormatter.parse(formula.take(length), isStreaming = true)
                        .any { it is ModelAnswerSegment.DisplayMath })
            }
            assertEquals("\\frac{1}{2}", ModelAnswerFormatter.parse(formula, isStreaming = true)
                .filterIsInstance<ModelAnswerSegment.DisplayMath>().single().latex)
        }
    }

    @Test
    fun listKeepsCompletedMathAndTheNextIncompleteFormulaDuringStreaming() {
        val item = ModelAnswerFormatter.parse("- \\(\\frac{1}{2}\\) then \\(\\sqrt{", isStreaming = true)
            .filterIsInstance<ModelAnswerSegment.InlineMathListItem>().single()
        assertEquals("\\frac{1}{2}", item.parts.filterIsInstance<ModelAnswerListPart.Math>().single().latex)
        assertEquals("\\(\\sqrt{", (item.parts.last() as ModelAnswerListPart.Text).text)
    }

    @Test
    fun newlineRepairPreservesLatexCommandsBeginningWithN() {
        val source = """\nabla \nu \neq \notin"""
        assertEquals(source, ModelAnswerFormatter.normalizeEscapedModelText(source))
    }

    @Test
    fun formatsScreenshotStyleInlineLatexWithoutCorruptingTimes() {
        val source = "So, \\(12.123 \\times 12.123 = 146.967129\\)."

        assertEquals("So, 12.123 × 12.123 = 146.967129.", ModelAnswerFormatter.formatInlineMath(source))
    }

    @Test
    fun splitsDisplayMathAndFormatsSuperscripts() {
        val segments = ModelAnswerFormatter.parse("First:\n\\[\n(a + b)^2 = a^2 + 2ab + b^2\n\\]\nDone.")

        assertTrue(segments.any { it is ModelAnswerSegment.DisplayMath })
        val math = (segments.first { it is ModelAnswerSegment.DisplayMath } as ModelAnswerSegment.DisplayMath).latex
        assertEquals("(a + b)² = a² + 2ab + b²", ModelAnswerFormatter.formatMath(math))
    }

    @Test
    fun recognizesStandaloneBoxedAnswer() {
        val segments = ModelAnswerFormatter.parse("The answer is:\n\\boxed{STRAWBERRY}.\nThere are 2 R's.")
        val boxed = segments.filterIsInstance<ModelAnswerSegment.DisplayMath>().single()

        assertEquals("STRAWBERRY", ModelAnswerFormatter.boxedContent(boxed.latex))
    }

    @Test
    fun preservesLatexInsideCodeFence() {
        val segments = ModelAnswerFormatter.parse("```latex\n\\times \\frac{1}{2}\n```")
        val code = segments.single() as ModelAnswerSegment.Code

        assertEquals("\\times \\frac{1}{2}", code.code)
        assertEquals("latex", code.language)
    }

    @Test
    fun formatsFractionsRootsAndGreekSymbols() {
        assertEquals(
            "x = (-b ± √(b² - 4ac)⁄2a), θ ≈ π",
            ModelAnswerFormatter.formatMath("x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}, \\theta \\approx \\pi")
        )
    }

    @Test
    fun routesComplexInlineFractionToNativeRenderer() {
        val segments = ModelAnswerFormatter.parse("Euler wrote \\(e^{i\\pi}+1=0\\), while \\(\\frac{a}{b}\\) is a fraction.")

        assertEquals(3, segments.size)
        assertTrue(segments[0] is ModelAnswerSegment.Text)
        assertEquals("\\frac{a}{b}", (segments[1] as ModelAnswerSegment.DisplayMath).latex)
        assertEquals(" is a fraction.", (segments[2] as ModelAnswerSegment.Text).text)
    }

    @Test
    fun supportsSingleDollarInlineMath() {
        val segments = ModelAnswerFormatter.parse("The ratio is $\\frac{x+1}{y-1}$ today.")

        assertEquals("The ratio is ", (segments[0] as ModelAnswerSegment.Text).text)
        assertEquals("\\frac{x+1}{y-1}", (segments[1] as ModelAnswerSegment.DisplayMath).latex)
        assertEquals(" today.", (segments[2] as ModelAnswerSegment.Text).text)
    }

    @Test
    fun preservesMatrixEnvironmentForNativeRenderer() {
        val source = "Matrix:\n\\begin{bmatrix}a & b \\\\ c & d\\end{bmatrix}\nDone."
        val math = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.DisplayMath>()
            .single()

        assertEquals("\\begin{bmatrix}a & b \\\\ c & d\\end{bmatrix}", math.latex)
    }

    @Test
    fun preservesCasesChemistryAndAlignedDisplayMath() {
        val source = """
            \[\begin{cases}x^2 & x \ge 0 \\ -x & x < 0\end{cases}\]
            $$\ce{2H2 + O2 -> 2H2O}$$
            \[\begin{aligned}a&=b+c\\d&=e-f\end{aligned}\]
        """.trimIndent()
        val math = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.DisplayMath>()

        assertEquals(3, math.size)
        assertTrue(math[0].latex.contains("\\begin{cases}"))
        assertEquals("\\ce{2H2 + O2 -> 2H2O}", math[1].latex)
        assertTrue(math[2].latex.contains("\\begin{aligned}"))
    }

    @Test
    fun decodesLiteralLineBreaksWithoutCorruptingLatexCommands() {
        val source = """\boxed{STRAWBERRY}.\n\nThere are 2 R's. \nabla is a command."""
        val normalized = ModelAnswerFormatter.normalizeEscapedModelText(source)

        assertEquals("\\boxed{STRAWBERRY}.\n\nThere are 2 R's. \\nabla is a command.", normalized)
        assertTrue(ModelAnswerFormatter.parse(normalized).any { it is ModelAnswerSegment.DisplayMath })
    }

    @Test
    fun normalizesDoubleEscapedLatexCommandsBeforeFormatting() {
        val source = """144 + 2.952 + 0.015129 = 146.967129 \\times 1"""

        assertEquals(
            "144 + 2.952 + 0.015129 = 146.967129 × 1",
            ModelAnswerFormatter.formatMath(source)
        )
    }

    @Test
    fun routesInlineBoxedAnswersToFormulaCard() {
        val segments = ModelAnswerFormatter.parse("The word is: \\boxed{STRAWBERRY}.")

        assertEquals("The word is: ", (segments[0] as ModelAnswerSegment.Text).text)
        assertEquals("\\boxed{STRAWBERRY}", (segments[1] as ModelAnswerSegment.DisplayMath).latex)
        assertEquals(".", (segments[2] as ModelAnswerSegment.Text).text)
    }

    @Test
    fun preservesInlineLatexSyntaxExamplesAsLiteralText() {
        val source = "Use `\\begin{bmatrix}a & b \\\\ c & d\\end{bmatrix}` for a matrix."
        val segments = ModelAnswerFormatter.parse(source)

        assertFalse(segments.any { it is ModelAnswerSegment.DisplayMath })
        assertEquals(source, (segments.single() as ModelAnswerSegment.Text).text)
    }

    @Test
    fun malformedFractionOrRootNeverCreatesAnEmptyFormulaCard() {
        val fraction = ModelAnswerFormatter.parse("- $\\frac$ : means division")
        val root = ModelAnswerFormatter.parse("$\\sqrt{}$ : means a square root")

        assertFalse(fraction.any { it is ModelAnswerSegment.DisplayMath })
        assertFalse(root.any { it is ModelAnswerSegment.DisplayMath })
        assertTrue((fraction.single() as ModelAnswerSegment.Text).text.contains("fraction"))
        assertTrue((root.single() as ModelAnswerSegment.Text).text.contains("square root"))
    }

    @Test
    fun recognizesMarkdownListsWithoutChangingMathematicalNegatives() {
        val source = """
            - \(\frac{b}{2a}\) is the vertex.
            - The discriminant is b^2 - 4ac.
            -4 is negative, and -b is a negative coefficient.
            - x sin(x) and - \cos(x) are negative terms.
        """.trimIndent()
        val text = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }

        assertTrue(text.contains("• "))
        assertTrue(text.contains("-4"))
        assertTrue(text.contains("-b"))
        assertTrue(text.contains("- x sin(x)"))
        assertTrue(text.contains("- cos(x)"))
        assertFalse(ModelAnswerFormatter.parse(source).any { it is ModelAnswerSegment.DisplayMath })
        assertTrue(ModelAnswerFormatter.parse(source).any { it is ModelAnswerSegment.InlineMathListItem })
    }

    @Test
    fun keepsInlineMathAtTheStartOfAListItemInOneListSegment() {
        val source = "- \\(\\frac{\\phantom{0}}{\\phantom{0}}\\): This represents a fraction."
        val item = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.InlineMathListItem>()
            .single()

        val math = item.parts.filterIsInstance<ModelAnswerListPart.Math>().single()
        assertEquals("\\frac{\\phantom{0}}{\\phantom{0}}", math.latex)
        assertEquals("\\frac{\\square}{\\square}", ModelAnswerFormatter.prepareLatexForRenderer(math.latex))
        assertEquals("(□⁄□)", ModelAnswerFormatter.formatMath(math.latex))
    }

    @Test
    fun recoversMalformedDelimiterBetweenTwoInlineListFormulas() {
        val source = "- \\(\\frac{1}{2}\\)\\(: \\(\\frac{\\phantom{0}}{\\phantom{0}}\\)\\: fraction symbol"
        val item = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.InlineMathListItem>()
            .single()
        val math = item.parts.filterIsInstance<ModelAnswerListPart.Math>()
        val text = item.parts.filterIsInstance<ModelAnswerListPart.Text>().joinToString("") { it.text }

        assertEquals(listOf("\\frac{1}{2}", "\\frac{\\phantom{0}}{\\phantom{0}}"), math.map { it.latex })
        assertTrue(text.contains("fraction symbol"))
        assertFalse(text.contains("\\("))
        assertEquals("\\frac{\\square}{\\square}", ModelAnswerFormatter.prepareLatexForRenderer(math[1].latex))
    }

    @Test
    fun keepsInlineCodeAsDedicatedListContentWithoutVisibleBackticks() {
        val source = "- `a` and `b` are matrix elements."
        val item = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.InlineMathListItem>()
            .single()

        assertEquals(listOf("a", "b"), item.parts.filterIsInstance<ModelAnswerListPart.Code>().map { it.code })
        assertFalse(item.parts.filterIsInstance<ModelAnswerListPart.Text>().any { it.text.contains('`') })
    }

    @Test
    fun removesMarkdownBoldMarkersAroundFormulaListItems() {
        val source = "6. **\\(\\sqrt{b^2 - 4ac}\\)**: **This is the discriminant root.**"
        val text = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }

        assertTrue(ModelAnswerFormatter.parse(source).any { it is ModelAnswerSegment.DisplayMath })
        assertFalse(text.contains("**"))
        assertTrue(text.contains("6. "))
        assertTrue(text.contains("This is the discriminant root."))
    }

    @Test
    fun convertsAsteriskAndPlusBulletsWithoutBreakingHorizontalRules() {
        val source = """
            *  Reflection: This involves light bouncing off a surface.
            *  Total Internal Reflection (TIR): Happens at the interface.
            +  Example 20: Prism focus.
            * * *
            ---
        """.trimIndent()
        val text = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }

        assertTrue(text.contains("• Reflection:"))
        assertTrue(text.contains("• Total Internal Reflection (TIR):"))
        assertTrue(text.contains("• Example 20:"))
        assertTrue(text.contains("* * *"))
        assertTrue(text.contains("---"))
        assertFalse(text.contains("*  Reflection:"))
    }

    @Test
    fun rendersDegreeSymbolsAndSubscriptsWithoutParensOrSnakeCaseCorruption() {
        val source = """
            interface (θ_c = 42^circ).
            critical angle (≈ 42^\circ) and (≈ 42^{\circ}).
            angle (θ_((i)) > θ_c) and (θ_i) and n_1 \sin i = n_2 \sin r.
            keep user_id and my_var_name and \int_0^1 \infty \top untouched.
        """.trimIndent()
        val text = ModelAnswerFormatter.parse(source)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }

        assertTrue(text.contains("interface (θ_c = 42°)."))
        assertTrue(text.contains("(≈ 42°) and (≈ 42°)"))
        assertTrue(text.contains("(θᵢ > θ_c)"))
        assertTrue(text.contains("(θᵢ)"))
        assertTrue(text.contains("n₁ sin i = n₂ sin r"))
        assertTrue(text.contains("user_id"))
        assertTrue(text.contains("my_var_name"))
        assertTrue(text.contains("∫₀¹"))
        assertTrue(text.contains("∞"))
        assertFalse(text.contains("^circ"))
        assertFalse(text.contains("((i))"))
        assertFalse(text.contains("_(c)"))
        assertFalse(text.contains("∈t"))
    }

    @Test
    fun keepsShortEmbeddedDoubleDollarMathInlineInsideParentheses() {
        val source = "between two media (\$\$n_1 \\to n_2\$\$) where the indices differ, and from denser (\$\$n_1 > n_2\$\$) to rarer."
        val segments = ModelAnswerFormatter.parse(source)

        assertFalse(segments.any { it is ModelAnswerSegment.DisplayMath })
        val text = segments.filterIsInstance<ModelAnswerSegment.Text>().joinToString("") { it.text }
        assertEquals("between two media (n₁ → n₂) where the indices differ, and from denser (n₁ > n₂) to rarer.", text)
    }

    @Test
    fun preserveBoldMarkersKeepsPairedBoldAndStripsDanglingMarkersAcrossMathSplit() {
        val boldProse = "**Key Concepts:**\n*  **Reflection:** bouncing light."
        val proseText = ModelAnswerFormatter.parse(boldProse, preserveBoldMarkers = true)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }
        assertEquals("**Key Concepts:**\n• **Reflection:** bouncing light.", proseText)

        val split = "6. **\\(\\sqrt{b^2 - 4ac}\\)**: **This is the discriminant root.**"
        val segments = ModelAnswerFormatter.parse(split, preserveBoldMarkers = true)
        assertTrue(segments.any { it is ModelAnswerSegment.DisplayMath })
        assertEquals("6. ", (segments[0] as ModelAnswerSegment.Text).text)
        assertEquals(": **This is the discriminant root.**", (segments[2] as ModelAnswerSegment.Text).text)
    }

    @Test
    fun keepsSimpleInlineMathBulletsInProseFlowSoBoldAndBulletsStayInline() {
        val source = """
            * **Example 20 (Reflection/TIR Focus):** This deals with **critical angle** (\(\theta_c = 42^\circ\)).
            * **Refraction:** Occurs when light passes *between* two media (__DD__n_1 \to n_2__DD__) where (__DD__n_1 \neq n_2__DD__).
            * **Total Internal Reflection (TIR):** Denser (__DD__n_{\text{incident}} > n_{\text{transmitted}}__DD__) and (\(\theta_i > \theta_c\)).
        """.trimIndent().replace("__DD__", "\$\$")
        val segments = ModelAnswerFormatter.parse(source, preserveBoldMarkers = true)

        assertFalse("Must not break simple inline-math bullets into InlineMathListItem", segments.any { it is ModelAnswerSegment.InlineMathListItem })
        assertFalse("Must not break embedded math into DisplayMath cards", segments.any { it is ModelAnswerSegment.DisplayMath })
        val text = segments.filterIsInstance<ModelAnswerSegment.Text>().joinToString("") { it.text }
        assertTrue(text.contains("• **Example 20 (Reflection/TIR Focus):**"))
        assertTrue(text.contains("(θ_c = 42°)"))
        assertTrue(text.contains("• **Refraction:** Occurs when light passes *between* two media (n₁ → n₂) where (n₁ ≠ n₂)."))
        assertTrue(text.contains("(n_(incident) > n_(transmitted))"))
        assertTrue(text.contains("(θᵢ > θ_c)"))
    }

    @Test
    fun parsesGfmMarkdownTableWithInlineMathAndAlignmentsWithoutBreakingRow() {
        val source = """
            Summary:
            | Feature | Example 19 | Example 20 |
            | :--- | :---: | ---: |
            | **Primary Phenomenon** | **Refraction:** (n₁ to n₂) | **TIR:** trapped |
            | **Governing Law** | Snell's Law | Critical angle: __DD__\sin i = \sin \theta_c = 1/\sqrt{n_2/n_1}__DD__ |
            | **Critical Angle** | — | (\(\theta_c = 42^\circ\)) |
            Done.
        """.trimIndent().replace("__DD__", "\$\$")
        val segments = ModelAnswerFormatter.parse(source, preserveBoldMarkers = true)

        val table = segments.filterIsInstance<ModelAnswerSegment.Table>().single()
        assertEquals(listOf("Feature", "Example 19", "Example 20"), table.headers)
        assertEquals(listOf(TableAlignment.Left, TableAlignment.Center, TableAlignment.Right), table.alignments)
        assertEquals(3, table.rows.size)
        assertEquals("**Primary Phenomenon**", table.rows[0][0])
        assertTrue(table.rows[1][2].contains("sin i = sin θ_c = 1/√(n₂/n₁)"))
        assertEquals("(θ_c = 42°)", table.rows[2][2])
        assertTrue(segments.last() is ModelAnswerSegment.Text)
        assertTrue((segments.last() as ModelAnswerSegment.Text).text.contains("Done."))
    }

    @Test
    fun preservesHorizontalRuleLinesWithoutStrippingDoubleMarkersIntoLoneStars() {
        val poem = "Intro:\n\n***\n\n**The Quiet Dawn**\n\n___\n\n* * *\n\n---\n\nOutro."
        val preserved = ModelAnswerFormatter.parse(poem, preserveBoldMarkers = true)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }
        assertEquals(poem, preserved)

        val stripped = ModelAnswerFormatter.parse(poem, preserveBoldMarkers = false)
            .filterIsInstance<ModelAnswerSegment.Text>()
            .joinToString("") { it.text }
        assertTrue(stripped.contains("\n***\n"))
        assertTrue(stripped.contains("\n___\n"))
        assertTrue(stripped.contains("\n* * *\n"))
        assertTrue(stripped.contains("\n---\n"))
        assertTrue(stripped.contains("\nThe Quiet Dawn\n"))
    }
}
