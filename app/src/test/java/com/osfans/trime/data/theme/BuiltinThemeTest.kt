// SPDX-FileCopyrightText: 2026 Rime community
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

import com.osfans.trime.data.theme.model.KeyActionToken
import com.osfans.trime.data.theme.model.LiquidKeyboard
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.ime.keyboard.KeyboardAsciiState
import com.osfans.trime.ime.keyboard.inputStartKeyboard
import com.osfans.trime.ime.keyboard.retainedKeyboard
import com.osfans.trime.util.get
import com.osfans.trime.util.sequence
import com.osfans.trime.util.string
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File

class BuiltinThemeTest :
    StringSpec({
        "per-key vertical offsets distinguish absent from explicit zero" {
            val json = kotlinx.serialization.json.Json
            json.decodeFromString<TextKeyboard.TextKey>("{}").keyTextOffsetY shouldBe null
            json.decodeFromString<TextKeyboard.TextKey>("{\"keyTextOffsetY\":0}").keyTextOffsetY shouldBe 0f
            json.decodeFromString<TextKeyboard.TextKey>("{\"keyTextOffsetY\":5}").keyTextOffsetY shouldBe 5f
        }
        val root = File("src/main/assets/shared")
        for ((id, name) in mapOf("iflytek.trime" to "New布局", "tongwenfeng.trime" to "标准")) {
            "$id loads from shipped sources with its picker name" {
                val sources = ThemeLoader.SourceLoader { resource -> ThemeLoader.findSourceFile(resource, listOf(root)) }
                val file = root.resolve("$id.yaml")
                // Parse explicitly so malformed YAML cannot silently fall back to native deployment.
                val node = ThemeYaml.parser.parseToYamlNode(file.readText())
                val theme = ThemeLoader.decodeSource(id, node) { resource -> sources.load(resource, null) }
                theme.name shouldBe name
                theme.presetKeys.getValue("Shift_L").shiftLock shouldBe "long"
                theme.presetKeys.getValue("Shift_L3").shiftLock shouldBe "click"
                // Check every resolved Shift, including inherited English layouts.
                val shifts = theme.presetKeyboards.values.flatMap { it.keys }
                    .filter { it.click == KeyActionToken.Plain("Shift_L") }
                shifts.isNotEmpty() shouldBe true
                shifts.forEach {
                    it.longClick shouldBe KeyActionToken.Plain("Shift_L")
                    it.doubleClick shouldBe KeyActionToken.Plain("Shift_L3")
                }
                theme.presetKeys.getValue("undo").send shouldBe "Control+z"
                theme.presetKeys.getValue("redo").send shouldBe "Control+Shift+z"
                val clear = theme.presetKeys.getValue("Ifly_clear_all")
                clear.send shouldBe "FUNCTION"
                clear.command shouldBe "clear_all"
                clear.text shouldBe ""
                val deleteKeys = theme.presetKeyboards.values.flatMap { it.keys }
                    .filter { (it.click as? KeyActionToken.Plain)?.token in setOf("BackSpace", "BackSpace2") }
                deleteKeys.isNotEmpty() shouldBe true
                for (name in listOf("BackSpace", "BackSpace2")) {
                    theme.presetKeys.getValue(name).label shouldBe "ic@backspace_outline"
                    theme.presetKeys.getValue(name).repeatable shouldBe true
                    theme.presetKeys.getValue(name).send shouldBe "BackSpace"
                }
                theme.presetKeys.getValue("BackSpace2").slideDelete shouldBe true
                theme.liquidKeyboard.fixedKeyBar.keys.contains("BackSpace") shouldBe true
                theme.presetKeys.getValue("restore_cleared").command shouldBe "restore_cleared"
                deleteKeys.forEach {
                    val name = (it.click as KeyActionToken.Plain).token
                    it.label.ifEmpty { theme.presetKeys.getValue(name).label } shouldBe "ic@backspace_outline"
                    it.swipeUp shouldBe KeyActionToken.Plain("Ifly_clear_all")
                    it.swipeDown shouldBe KeyActionToken.Plain("restore_cleared")
                }
                theme.toolBar.primaryButton?.action shouldBe "menu_keyboard"
                theme.toolBar.buttons.first().foreground.style shouldBe "ic@keyboard_close"
                theme.toolBar.buttons.takeLast(2).map { it.foreground.style } shouldBe listOf("ic@redo", "ic@undo")
                theme.toolBar.buttons.forEach { it.size shouldBe listOf(40, 40) }
                theme.presetKeys.getValue("undo").label shouldBe "ic@undo"
                theme.presetKeys.getValue("redo").label shouldBe "ic@redo"
                theme.toolBar.buttons.takeLast(2).map { it.action } shouldBe listOf("redo", "undo")
                theme.liquidKeyboard.fixedKeyBar.keys.forEach { theme.presetKeys.containsKey(it) shouldBe true }
                val builtinEmojiKeyboard = theme.liquidKeyboard.keyboards.single { it.id == "emoji" }
                builtinEmojiKeyboard.type shouldBe LiquidKeyboard.DataType.SINGLE
                builtinEmojiKeyboard.keys.first() shouldBe LiquidKeyboard.KeyItem("🙂")
                builtinEmojiKeyboard.keys.any { it.text.contains("[旺柴]") || it.text.contains("[狗头]") } shouldBe false

                val letterLayouts = if (id == "iflytek.trime") listOf("default") else listOf("default", "letter")
                for (layout in letterLayouts) {
                    val letters = theme.presetKeyboards.getValue(layout).keys.filter {
                        val token = (it.click as? KeyActionToken.Plain)?.token.orEmpty()
                        token.length == 1 && token[0] in 'a'..'z'
                    }
                    letters.size shouldBe 26
                    letters.forEach { key ->
                        val letter = (key.click as KeyActionToken.Plain).token
                        key.popup.first() shouldBe (key.longClick as KeyActionToken.Plain).token
                        key.popup shouldBe if (id == "iflytek.trime" && letter == "m") {
                            listOf("Ifly_symbol_m", "Ifly_symbol_apostrophe", "Letter_commit_M", "Letter_commit_m")
                        } else {
                            listOf(
                                (key.longClick as KeyActionToken.Plain).token,
                                "Letter_commit_$letter",
                                "Letter_commit_${letter.uppercase()}",
                            )
                        }
                        key.swipeUp shouldBe null
                        key.composing shouldBe null
                        for (choice in listOf(letter, letter.uppercase())) {
                            val action = theme.presetKeys.getValue("Letter_commit_$choice")
                            action.label shouldBe choice
                            action.commit shouldBe choice
                            action.send shouldBe ""
                            action.text shouldBe ""
                        }
                    }
                }

                // Only unambiguous punctuation hints and popup choices go through Rime.
                // 标准 keeps ? on M and paired parentheses on L.
                val punctuation = if (id == "iflytek.trime") {
                    mapOf(
                        "s" to "exclam",
                        "f" to "slash",
                        "l" to "question",
                        "b" to "colon",
                        "n" to "semicolon",
                    )
                } else {
                    mapOf(
                        "h" to "exclam",
                        "b" to "semicolon",
                        "n" to "colon",
                        "m" to "question",
                    )
                }
                for (layout in letterLayouts) {
                    val keys = theme.presetKeyboards.getValue(layout).keys
                    for ((letter, send) in punctuation) {
                        val key = keys.single { it.click == KeyActionToken.Plain(letter) }
                        val token = (key.longClick as KeyActionToken.Plain).token
                        key.popup.contains(token) shouldBe true
                        val action = theme.presetKeys.getValue(token)
                        action.send shouldBe send
                        action.commit shouldBe ""
                        action.text shouldBe ""
                    }
                    if (id == "tongwenfeng.trime") {
                        val l = keys.single { it.click == KeyActionToken.Plain("l") }
                        l.longClick shouldBe KeyActionToken.Plain("(){Left}")
                        l.popup.first() shouldBe "(){Left}"
                    }
                }

                theme.presetKeys.getValue("Ifly_separator").send shouldBe "apostrophe"
                theme.presetKeys.getValue("Return").label shouldBe "ic@keyboard_return"
                theme.toolBar.buttons.first { it.action == "Keyboard_editor" }
                    .foreground.style shouldBe "ic@arrow_all"
                theme.presetKeys.values.any { "撤銷" in it.label } shouldBe false
                for (layout in letterLayouts) {
                    theme.presetKeyboards.getValue(layout).keys
                        .first { it.click == KeyActionToken.Plain("Shift_L") }
                        .composing shouldBe if (id == "iflytek.trime") KeyActionToken.Plain("Ifly_separator") else null
                }
                if (id == "iflytek.trime") {
                    val m = theme.presetKeyboards.getValue("default").keys
                        .first { it.click == KeyActionToken.Plain("m") }
                    m.swipeUp shouldBe null
                    m.swipeDown shouldBe null
                    m.swipeLeft shouldBe null
                    m.swipeRight shouldBe null
                    m.composing shouldBe null
                    m.labelSymbol shouldBe "、'"
                    m.longClick shouldBe KeyActionToken.Plain("Ifly_symbol_m")
                    m.popup.first() shouldBe "Ifly_symbol_m"
                    m.popup shouldBe listOf("Ifly_symbol_m", "Ifly_symbol_apostrophe", "Letter_commit_M", "Letter_commit_m")
                    theme.presetKeys.getValue("Ifly_symbol_m").commit shouldBe "、"
                    theme.presetKeys.getValue("Ifly_symbol_m").command shouldBe ""
                    theme.presetKeys.getValue("Ifly_symbol_apostrophe").commit shouldBe "'"
                    theme.presetKeys.getValue("Ifly_symbol_apostrophe").command shouldBe ""
                }
                val layouts = theme.presetKeyboards
                val letters = layouts.getValue("default")
                letters.asciiMode shouldBe 0
                letters.lock shouldBe true
                letters.resetAsciiMode shouldBe false
                letters.asciiKeyboard shouldBe ""
                layouts.getValue("number").asciiMode shouldBe 1
                val symbolAction = KeyActionToken.Plain(if (id == "iflytek.trime") "Ifly_symbols" else "Keyboard_bqrw")
                val mainWidths = if (id == "iflytek.trime") {
                    listOf(18.0, 13.0, 39.0, 10.0, 20.0)
                } else {
                    listOf(18.0, 13.0, 34.0, 10.0, 10.0, 15.0)
                }
                for (layout in letterLayouts) {
                    val keyboard = layouts.getValue(layout)
                    keyboard.keys.any { it.click == symbolAction } shouldBe false
                    val bottomRow = keyboard.keys.dropWhile { it.click != KeyActionToken.Plain("Keyboard_number") }
                    val widths = bottomRow.map { key ->
                        (key.width.takeIf { it > 0f } ?: keyboard.width.takeIf { it > 0f } ?: 10f).toDouble()
                    }
                    widths shouldBe mainWidths
                    widths.sum() shouldBe 100.0
                }
                val numberKeys = layouts.getValue("number").keys
                if (id == "iflytek.trime") {
                    numberKeys.size shouldBe 19
                    numberKeys.all { it.width == 20f } shouldBe true
                    numberKeys[10].click shouldBe KeyActionToken.Plain("Ifly_back")
                    numberKeys[10].rowSpan shouldBe 2
                    val slash = numberKeys[9]
                    slash.click shouldBe KeyActionToken.Plain("Literal_slash")
                    val space = numberKeys[15]
                    space.click shouldBe KeyActionToken.Plain("Ifly_space")
                    space.longClick shouldBe KeyActionToken.Plain("Mode_switch")
                    space.swipeLeft shouldBe KeyActionToken.Plain("Left")
                    space.swipeRight shouldBe KeyActionToken.Plain("Right")
                    theme.presetKeys.getValue("Ifly_number_math_minus").label shouldBe "−"
                    theme.presetKeys.getValue("Ifly_number_math_minus").commit shouldBe "−"
                    val operatorPopups = mapOf(
                        "plus" to listOf("±", "×", "="),
                        "minus" to listOf("_", "−", "—"),
                        "Literal_slash" to listOf("÷", "\\", "|"),
                    )
                    operatorPopups.forEach { (operator, symbols) ->
                        val key = numberKeys.single { it.click == KeyActionToken.Plain(operator) }
                        key.popup.map { theme.presetKeys.getValue(it).label } shouldBe symbols
                        key.popup.map { theme.presetKeys.getValue(it).commit } shouldBe symbols
                    }
                    numberKeys.none { it.click == symbolAction } shouldBe true
                    numberKeys.any { it.click == KeyActionToken.Plain("comma") } shouldBe false
                } else {
                    val numberWidths = listOf(18.0, 11.5, 19.5, 19.5, 19.5, 12.0)
                    numberKeys.size shouldBe numberWidths.size * 4
                    numberKeys.chunked(numberWidths.size).forEach { row ->
                        row.map { it.width.toDouble() } shouldBe numberWidths
                        row.sumOf { it.width.toDouble() } shouldBe 100.0
                    }
                    val movedSymbols = numberKeys.single { it.click == symbolAction }
                    movedSymbols.labelSymbol shouldBe "简洁"
                    movedSymbols.longClick shouldBe KeyActionToken.Plain("{hide_key_symbol}{hide_key_hint}")
                    movedSymbols.swipeUp shouldBe KeyActionToken.Plain("Color_switch")
                    movedSymbols.swipeDown shouldBe KeyActionToken.Plain("Color_switch")
                    movedSymbols.keyBackColor shouldBe "bgn"
                    movedSymbols.keyTextColor shouldBe "tgn"
                    numberKeys.single { it.click == KeyActionToken.Plain(".") }
                        .longClick shouldBe KeyActionToken.Plain("Literal_slash")
                }
                for (layout in letterLayouts) {
                    val shift = layouts.getValue(layout).keys.first { it.click == KeyActionToken.Plain("Shift_L") }
                    shift.composing shouldBe if (id == "iflytek.trime") KeyActionToken.Plain("Ifly_separator") else null
                    shift.longClick shouldBe KeyActionToken.Plain("Shift_L")
                    shift.doubleClick shouldBe KeyActionToken.Plain("Shift_L3")
                    theme.presetKeys.getValue("Shift_L").send shouldBe "Shift_L"
                }
                for (trigger in listOf("open", "focus", "Send", "backspace", "swipe clear")) {
                    for (pad in listOf("default", "number")) {
                        val restarting = trigger !in listOf("open", "focus")
                        val resolved = inputStartKeyboard(1, restarting, pad)
                        resolved shouldBe if (restarting) pad else "default"
                        val config = layouts.getValue(resolved)
                        // Visit number, then letters: an implicit return must not
                        // revive the old locked number panel in either language.
                        for (request in listOf("", ".ascii")) {
                            retainedKeyboard(request, resolved, config.lock, "number", config.asciiKeyboard, layouts.keys) shouldBe resolved
                        }
                        for (mode in listOf(false, true)) {
                            val state = KeyboardAsciiState()
                            state.select(config.asciiMode == 1, mode) shouldBe if (resolved == "number") true else mode
                        }
                    }
                }
                theme.presetKeyboards.containsKey("default") shouldBe true
                theme.presetKeys.containsKey("Keyboard_number") shouldBe true
                theme.presetColorSchemes.containsKey("default") shouldBe true
                theme.fallbackColors.isNotEmpty() shouldBe true
                theme.presetKeyboards.getValue("number").lock shouldBe true
                // Named actions must resolve after includes; single characters and symbol
                // strings are intentional literal input, and these names are native keys.
                val nativeKeys = setOf(
                    "at", "colon", "comma", "exclam", "minus", "period",
                    "plus", "question", "semicolon", "slash",
                )
                val literalFaces = setOf("QwQ", "QAQ", "T_T", "o_O")
                fun checkAction(action: String) {
                    if (action.matches(Regex("[A-Za-z_][A-Za-z_0-9]+"))) {
                        withClue("Unresolved action: $action") {
                            (action in theme.presetKeys || action in nativeKeys || action in literalFaces) shouldBe true
                        }
                    }
                    Regex("\\{([A-Za-z_][A-Za-z_0-9]+)}").findAll(action).forEach {
                        withClue("Unresolved sequence: $action") {
                            (it.groupValues[1] in theme.presetKeys) shouldBe true
                        }
                    }
                }
                theme.presetKeyboards.values.flatMap { it.keys }.forEach { key ->
                    listOf(
                        key.click, key.doubleClick, key.lazyDoubleClick, key.longClick,
                        key.swipeUp, key.swipeDown, key.swipeLeft, key.swipeRight,
                        key.composing, key.hasMenu, key.paging, key.combo, key.ascii,
                    ).filterIsInstance<KeyActionToken.Plain>().forEach { checkAction(it.token) }
                    key.popup.forEach { checkAction(it) }
                }
                theme.presetKeys.values.forEach {
                    if (it.label.endsWith("_labels")) it.label shouldBe "enter_labels"
                }
                theme.liquidKeyboard.fixedKeyBar.keys.forEach { checkAction(it) }
                (theme.toolBar.buttons + listOfNotNull(theme.toolBar.primaryButton)).forEach {
                    checkAction(it.action)
                    checkAction(it.longPressAction)
                }
                theme.toolBar.buttons.first().action shouldBe "Hide"
                val emoji = theme.presetKeys.getValue("liquid_keyboard_emoji")
                emoji.command shouldBe "liquid_keyboard"
                emoji.option shouldBe "emoji"
                theme.liquidKeyboard.keyboards.first { it.id == emoji.option }.keys.isNotEmpty() shouldBe true
                if (id == "iflytek.trime") {
                    val editor = theme.presetKeyboards.getValue("editor")
                    editor.leftKeyWidth shouldBe 20f
                    editor.width shouldBe editor.leftKeyWidth
                    editor.columns shouldBe 4
                    editor.leftKeys.size shouldBe 4
                    editor.keys.size shouldBe 12
                    val liquidKeyboards = theme.liquidKeyboard.keyboards.associateBy { it.id }
                    fun liquidTexts(keyboardId: String) = liquidKeyboards.getValue(keyboardId).keys.map { it.text }
                    listOf(
                        "@qq.com",
                        "@outlook.com",
                        "@protonmail.com",
                        "@tuta.com",
                        "@tutamail.com",
                        "@astermail.org",
                        "@aster.cx",
                    ).all { it in liquidTexts("email") } shouldBe true
                    listOf(
                        "@163.com",
                        "@126.com",
                        "@icloud.com",
                        "@sina.com",
                        "@hotmail.com",
                        "@foxmail.com",
                        "@139.com",
                        "@189.cn",
                        "@aliyun.com",
                        "@live.com",
                    ).all { it !in liquidTexts("email") } shouldBe true
                    listOf(
                        "https://",
                        ".com.cn",
                        ".io",
                        ".gov",
                        ".xyz",
                    ).all { it in liquidTexts("web") } shouldBe true
                    listOf("∛", "∂", "∩", "∅")
                        .all { it in liquidTexts("math") } shouldBe true
                    listOf("☂", "⚡", "✔", "❎")
                        .all { it in liquidTexts("special") } shouldBe true
                    listOf("|", "\\", "€", "=")
                        .all { it in liquidTexts("en") } shouldBe true
                    theme.toolBar.buttons.any { it.action == "Ifly_symbols" } shouldBe true
                    theme.toolBar.buttons.any { it.action == "liquid_keyboard_emoji" } shouldBe false
                    theme.toolBar.buttons.map { it.action } shouldBe listOf(
                        "Hide",
                        "VOICE_ASSIST",
                        "Ifly_symbols",
                        "clipboard_window",
                        "quick_phrase_window",
                        "Keyboard_editor",
                        "redo",
                        "undo",
                    )
                } else {
                    theme.toolBar.buttons.any { it.action == "liquid_keyboard_emoji" } shouldBe true
                }
                for (layout in letterLayouts) {
                    val keys = theme.presetKeyboards.getValue(layout).keys
                    val comma = keys.single { it.click == KeyActionToken.Plain(",") }
                    comma.longClick shouldBe KeyActionToken.Plain("comma")
                    comma.popup shouldBe listOf(
                        "comma", "semicolon", "colon", "Literal_left_book", "Literal_right_book",
                        "Literal_left_parenthesis", "Literal_right_parenthesis", "Literal_left_double_quote",
                        "Literal_right_double_quote", "Literal_left_single_quote", "Literal_right_single_quote",
                        "Literal_ideographic_comma",
                    )
                    val period = keys.single { it.click == KeyActionToken.Plain(".") }
                    period.longClick shouldBe KeyActionToken.Plain("period")
                    period.popup shouldBe listOf(
                        "Literal_chinese_period", "Literal_period", "exclam", "question", "Literal_ellipsis",
                        "Literal_percent", "Literal_plus", "Literal_minus", "Literal_multiply", "Literal_divide",
                        "Literal_equal", "Literal_middle_dot",
                    )
                    for ((name, symbol) in mapOf(
                        "Literal_left_book" to "《",
                        "Literal_right_book" to "》",
                        "Literal_left_parenthesis" to "（",
                        "Literal_right_parenthesis" to "）",
                        "Literal_left_double_quote" to "“",
                        "Literal_right_double_quote" to "”",
                        "Literal_left_single_quote" to "‘",
                        "Literal_right_single_quote" to "’",
                        "Literal_chinese_period" to "。",
                        "Literal_period" to ".",
                        "Literal_ellipsis" to "…",
                        "Literal_middle_dot" to "·",
                        "Literal_ideographic_comma" to "、",
                        "Literal_percent" to "%",
                        "Literal_plus" to "+",
                        "Literal_minus" to "-",
                        "Literal_multiply" to "×",
                        "Literal_slash" to "/",
                        "Literal_divide" to "÷",
                        "Literal_equal" to "=",
                    )) {
                        theme.presetKeys.getValue(name).label shouldBe symbol
                        theme.presetKeys.getValue(name).commit shouldBe symbol
                        theme.presetKeys.getValue(name).send shouldBe ""
                        theme.presetKeys.getValue(name).text shouldBe ""
                    }
                }
                if (id == "tongwenfeng.trime") {
                    theme.toolBar.buttons.map { it.action } shouldBe listOf(
                        "Hide",
                        "VOICE_ASSIST",
                        "liquid_keyboard_emoji",
                        "clipboard_window",
                        "quick_phrase_window",
                        "Keyboard_editor",
                        "Mode_switch",
                        "redo",
                        "undo",
                    )
                }
                theme.toolBar.buttons[1].foreground.style shouldBe "ic@microphone"
                // Menu and Hide stay fixed; the middle strip scrolls when its 40dp targets overflow.
                val toolbarButtons = theme.toolBar.buttons + listOfNotNull(theme.toolBar.primaryButton)
                val toolbarWidth = toolbarButtons.sumOf { it.size.first() } +
                    (theme.toolBar.buttons.size - 1) * theme.toolBar.buttonSpacing
                toolbarWidth shouldBe if (id == "tongwenfeng.trime") 440 else 395
                for (screenWidth in listOf(360, 411)) {
                    val fixedWidth = theme.toolBar.primaryButton!!.size.first() + theme.toolBar.buttons.first().size.first()
                    (screenWidth - fixedWidth >= 280) shouldBe true
                }
                val toolbarActions = theme.toolBar.buttons.map { it.action } + theme.toolBar.primaryButton?.action
                toolbarActions.containsAll(listOf("undo", "redo")) shouldBe true
                if (id == "iflytek.trime") {
                    val standard = ThemeLoader.decodeSource("tongwenfeng.trime", sources.load("tongwenfeng.trime", null)!!) { null }
                    theme.style.candidateViewHeight shouldBe standard.style.candidateViewHeight
                    theme.style.commentHeight shouldBe standard.style.commentHeight
                    theme.style.verticalGap shouldBe standard.style.verticalGap
                    theme.style.horizontalGap shouldBe standard.style.horizontalGap
                    theme.style.keyHeight shouldBe standard.style.keyHeight
                    theme.style.keyboardHeight shouldBe standard.style.keyboardHeight
                    theme.style.keyboardHeightLand shouldBe standard.style.keyboardHeightLand
                    theme.style.keyboardPaddingBottom shouldBe 0
                    theme.style.keyboardPaddingLandBottom shouldBe 0
                    theme.presetKeyboards.getValue("default").labelTransform shouldBe TextKeyboard.LabelTransform.NONE
                    toolbarActions.containsAll(listOf("Hide", "Ifly_symbols", "Keyboard_editor")) shouldBe true
                    val symbolsButton = theme.toolBar.buttons.first { it.action == "Ifly_symbols" }
                    symbolsButton.foreground.style shouldBe "符"
                    symbolsButton.longPressAction shouldBe "{hide_key_symbol}{hide_key_hint}"
                    for (scheme in listOf("default", "light")) {
                        val colors = theme.presetColorSchemes.getValue(scheme)
                        colors["key_symbol_color"] shouldBe colors["off_key_symbol_color"]
                        (colors["key_symbol_color"] != colors["key_back_color"]) shouldBe true
                        colors["on_key_symbol_color"] shouldBe "0xffffffff"
                    }
                    theme.toolBar.primaryButton?.background shouldBe standard.toolBar.primaryButton?.background
                    theme.toolBar.primaryButton?.foreground shouldBe standard.toolBar.primaryButton?.foreground
                    theme.toolBar.buttonSpacing shouldBe standard.toolBar.buttonSpacing
                    theme.toolBar.buttons.forEach { it.foreground.padding shouldBe standard.toolBar.buttons.first().foreground.padding }
                    theme.presetKeyboards.getValue("number").keys
                        .none { it.click == KeyActionToken.Plain("Ifly_symbols") } shouldBe true
                    val mainKeys = theme.presetKeyboards.getValue("default").keys
                    mainKeys.any { it.click == KeyActionToken.Plain("Keyboard_number") } shouldBe true
                    mainKeys.any { it.click == KeyActionToken.Plain("Return") } shouldBe true
                    mainKeys.first { it.click == KeyActionToken.Plain("Ifly_space") }
                        .longClick shouldBe KeyActionToken.Plain("Mode_switch")
                    theme.liquidKeyboard.fixedKeyBar.position shouldBe LiquidKeyboard.KeyBar.Position.LEFT
                    theme.liquidKeyboard.fixedKeyBar.width shouldBe 18f
                    theme.liquidKeyboard.fixedKeyBar.keys shouldBe listOf("space1", "BackSpace", "Return2", "liquid_keyboard_exit")
                    theme.liquidKeyboard.keyboards.first().keys.isNotEmpty() shouldBe true
                    ColorSchemeResolver.resolve(theme.presetColorSchemes, "default", true, false)["key_back_color"] shouldBe "0xffffffff"
                    ColorSchemeResolver.resolve(theme.presetColorSchemes, "light", true, true)["key_back_color"] shouldBe "0xff444444"
                    ColorSchemeResolver.resolve(theme.presetColorSchemes, "default", false, false)["key_back_color"] shouldBe "0xff444444"
                    theme.style.keyHeight shouldBe 48
                    theme.style.keyFont shouldBe ThemeLoader.decodeSource("tongwenfeng.trime", sources.load("tongwenfeng.trime", null)!!) { null }.style.keyFont
                    theme.presetColorSchemes.getValue("default")["key_back_color"] shouldBe "0xff444444"
                    theme.presetKeyboards.keys shouldBe setOf("default", "number", "editor")
                    theme.liquidKeyboard.keyboards.map { it.name } shouldBe listOf("表情", "常用", "中文", "英文", "网址", "数学", "邮箱", "特殊")
                }
                ThemeLoader.loadFromSource(id, file, sources).shouldBeInstanceOf<ThemeLoader.ThemeLoadResult.Success>()
                ThemeLoader.loadSourceNode(id, file, sources)?.get("name")?.string shouldBe name
            }
        }

        "Frost keeps shape mode fixed and resets Chinese punctuation" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
            val switches = schema["switches"]!!.sequence!!.items.associateBy { it["name"]?.string }
            switches.containsKey("full_shape") shouldBe false
            switches["ascii_punct"]?.get("reset")?.string shouldBe "0"
            switches.containsKey("chaifen") shouldBe false
            val filters = schema["engine"]!!["filters"]!!.sequence!!.items.map { it.string }
            for (option in listOf("chaifen", "chaifen_all")) {
                filters.contains("simplifier@$option") shouldBe false
                schema[option] shouldBe null
            }
        }

        "Frost enables the existing streaming emoji converter by default" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
            val switches = schema["switches"]!!.sequence!!.items.associateBy { it["name"]?.string }
            switches["emoji"]?.get("reset")?.string shouldBe "1"
            val filters = schema["engine"]!!["filters"]!!.sequence!!.items.map { it.string }
            filters.count { it == "simplifier@emoji" } shouldBe 1
            schema["emoji"]?.get("option_name")?.string shouldBe "emoji"
            schema["emoji"]?.get("opencc_config")?.string shouldBe "emoji.json"
            schema["translator"]?.get("spelling_hints")?.string shouldBe "0"
            schema["translator"]?.get("always_show_comments")?.string shouldBe "false"
        }

        "Frost punctuation remains Chinese while letter shape is fixed" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
            val defaults = ThemeYaml.parser.parseToYamlNode(root.resolve("default.yaml").readText())
            val punctuation = ThemeYaml.parser.parseToYamlNode(root.resolve("punctuation.yaml").readText())
            defaults["switcher"]!!["save_options"]!!.sequence!!.items.map { it.string }
                .contains("full_shape") shouldBe false
            for (file in listOf("trime.yaml", "tongwenfeng.trime.yaml")) {
                val theme = ThemeYaml.parser.parseToYamlNode(root.resolve(file).readText())
                theme["preset_keys"]?.get("Zenkaku_Hankaku") shouldBe null
            }
            for (shape in listOf("full_shape", "half_shape")) {
                schema["punctuator"]?.get(shape)?.get("__include")?.string shouldBe "default:/punctuator/$shape"
                defaults["punctuator"]?.get(shape)?.get("__include")?.string shouldBe "punctuation:/$shape"
                for ((key, value) in mapOf("?" to "？", "," to "，", "." to "。")) {
                    punctuation[shape]?.get(key)?.get("commit")?.string shouldBe value
                }
            }
            for (key in listOf("?", ",", ".")) {
                punctuation["ascii_style"]?.get(key)?.get("commit")?.string shouldBe key
            }
        }

        "Frost defaults native correction off through a bundled patch" {
            val patch = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.custom.yaml").readText())
            patch["patch"]?.get("translator/enable_correction")?.string shouldBe "false"
            // Letter-swap derives are added at runtime by the switch, not baked into the
            // bundled off patch, so they cannot bypass 「拼音纠错」.
            patch["patch"]?.get("speller/algebra/+") shouldBe null
            patch["patch"]?.get("speller/algebra") shouldBe null
            ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
        }

        "Frost schema keeps 简拼 and ü algebra and does not bake in letter-swap derives" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
            val algebra = schema["speller"]!!["algebra"]!!.sequence!!.items.map { it.string }
            algebra.contains("abbrev/^([a-z]).+$/\$1/") shouldBe true
            algebra.contains("abbrev/^([zcs]h).+$/\$1/") shouldBe true
            algebra.contains("derive/^([a-z]+)\$/\\U\$1/") shouldBe true
            algebra.contains("derive/^([nl])ve$/\$1ue/") shouldBe true
            algebra.contains("derive/^([jqxy])u/\$1v/") shouldBe true
            algebra.contains("derive/^([nl])ue$/\$1ve/") shouldBe true
            algebra.contains("derive/^([jqxy])v/\$1u/") shouldBe true
            algebra.any { it?.contains("([wfghkz])ei") == true } shouldBe false
            algebra.any { it?.contains("hzi") == true } shouldBe false
            // Side-effect zh/ch/sh transpositions (hzi → zhi) stay disabled.
            algebra.any { it?.contains("([zcs])h(a|e|i|u|") == true } shouldBe false
        }

        "Frost bundles no character decomposition lookup or comments" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("rime_frost.schema.yaml").readText())
            val dependencies = schema["schema"]!!["dependencies"]!!.sequence!!.items.map { it.string }
            dependencies.contains("radical_pinyin") shouldBe false
            val engine = schema["engine"]!!
            for (section in listOf("processors", "segmentors", "translators", "filters")) {
                engine[section]!!.sequence!!.items.map { it.string!! }.forEach {
                    it.contains("radical") shouldBe false
                    it.contains("chaifen") shouldBe false
                }
            }
            schema["radical_lookup"] shouldBe null
            schema["radical_reverse_lookup"] shouldBe null
            schema["recognizer"]!!["patterns"]!!["radical_lookup"] shouldBe null
            root.resolve("radical_pinyin.dict.yaml").exists() shouldBe false
            File("data/rime-frost/opencc").listFiles().orEmpty()
                .filter { it.name.contains("chaifen") } shouldBe emptyList()
        }

        "only Frost and its dependency schemas are bundled" {
            root.listFiles()!!.filter { it.name.endsWith(".schema.yaml") }
                .map { it.name.removeSuffix(".schema.yaml") }.toSet() shouldBe
                setOf("rime_frost", "melt_eng", "rime_frost_aux", "chen_eng")
        }

        "chen_eng shares the English dictionary with its own prism and user dictionary" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("chen_eng.schema.yaml").readText())
            val translator = schema["translator"]
            translator?.get("dictionary")?.string shouldBe "melt_eng"
            translator?.get("prism")?.string shouldBe "chen_eng"
            translator?.get("user_dict")?.string shouldBe "chen_eng"
            translator?.get("enable_completion")?.string shouldBe "true"
        }

        "chen_eng ranks completions with attributed frequency data for melt_eng words" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("chen_eng.schema.yaml").readText())
            schema["schema"]?.get("version")?.string shouldBe "1.2"
            schema["chen_eng_translator"]?.get("frequent_completions")?.string shouldBe "8"
            val lines = root.resolve("en_dicts/chen_eng_rank.txt").readLines()
            lines.filter { it.startsWith("#") }.joinToString("\n") shouldContain "CC BY-SA 4.0"
            val ranked = lines.filterNot { it.isBlank() || it.startsWith("#") }.map { it.split('\t') }
            ranked.take(5).map { it[0] } shouldBe listOf("the", "to", "and", "of", "in")
            val dictionary = listOf("en_dicts/en_ext.dict.yaml", "en_dicts/en.dict.yaml")
                .flatMap { root.resolve(it).readText().substringAfter("\n...\n").lines() }
                .filterNot { it.isBlank() || it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size >= 2 }
                .map { it[0] to it[1] }
                .toSet()
            for (fields in ranked) {
                val entry = fields[0] to (fields.getOrNull(1) ?: fields[0])
                withClue(entry) { dictionary.contains(entry) shouldBe true }
            }
        }

        "chen_eng is excluded from the default schema list" {
            val defaults = ThemeYaml.parser.parseToYamlNode(root.resolve("default.yaml").readText())
            val schemas = defaults["schema_list"]!!.sequence!!.items.map { it["schema"]?.string }
            schemas shouldBe listOf("rime_frost")
            schemas.contains("chen_eng") shouldBe false
        }

        "chen_eng offers contractions without the apostrophe and from full forms" {
            val schema = ThemeYaml.parser.parseToYamlNode(root.resolve("chen_eng.schema.yaml").readText())
            val algebra = schema["speller"]?.get("algebra")!!.sequence!!.items.map { it.string }
            algebra.first() shouldBe "derive/'//"
            val melt = ThemeYaml.parser.parseToYamlNode(
                root.resolve("melt_eng.dict.yaml").readText().substringBefore("\n...\n"),
            )
            melt["import_tables"]!!.sequence!!.items.map { it.string }.first() shouldBe "en_dicts/en_contractions"
            fun entries(name: String) = root.resolve(name).readText().substringAfter("\n...\n").lines()
                .filterNot { it.isBlank() || it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size >= 2 }
            val contractions = entries("en_dicts/en_contractions.dict.yaml")
            fun texts(code: String) = contractions.filter { it[1] == code }.sortedByDescending { it.getOrNull(2)?.toInt() ?: 0 }.map { it[0] }
            texts("iam") shouldBe listOf("I'm", "I am")
            texts("donot") shouldBe listOf("don't", "do not")
            texts("isnot") shouldBe listOf("isn't", "is not")
            texts("cannot") shouldBe listOf("cannot", "can't", "can not")
            texts("willnot") shouldBe listOf("won't", "will not")
            texts("were") shouldBe listOf("were")
            // Every contraction listed here is also a word of the main English tables.
            val words = (entries("en_dicts/en_ext.dict.yaml") + entries("en_dicts/en.dict.yaml")).map { it[0] }.toSet()
            for (text in contractions.map { it[0] }.filter { "'" in it }) {
                withClue(text) { words.contains(text) shouldBe true }
            }
        }

        "default ascii composer does not turn Caps Lock input into delimited uppercase words" {
            val defaults = ThemeYaml.parser.parseToYamlNode(root.resolve("default.yaml").readText())
            defaults["ascii_composer"]?.get("good_old_caps_lock")?.string shouldBe "false"
        }

        "the old include id prevents both loading and picker metadata expansion" {
            val sources = ThemeLoader.SourceLoader { resource -> ThemeLoader.findSourceFile(resource, listOf(root)) }
            val broken = File.createTempFile("iflytek", ".yaml")
            try {
                broken.writeText(root.resolve("iflytek.trime.yaml").readText().replace("tongwenfeng.trime:/", "tongwenfeng:/"))
                val node = ThemeYaml.parser.parseToYamlNode(broken.readText())
                shouldThrow<ThemeDslExpander.UnresolvedReference> {
                    ThemeLoader.decodeSource("iflytek.trime", node) { resource -> sources.load(resource, null) }
                }
                ThemeLoader.loadFromSource("iflytek.trime", broken, sources) shouldBe null
                ThemeLoader.loadSourceNode("iflytek.trime", broken, sources) shouldBe null
            } finally {
                broken.delete()
            }
        }

        "the legacy resource is shipped but excluded from the picker" {
            root.resolve("trime.yaml").isFile shouldBe true
            val dir = kotlin.io.path.createTempDirectory("legacy-theme").toFile()
            try {
                root.resolve("trime.yaml").copyTo(dir.resolve("trime.yaml"))
                ThemeFilesManager.listThemes(dir) shouldBe emptyList()
            } finally {
                dir.deleteRecursively()
            }
        }
    })
