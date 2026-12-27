package com.example.myapplication.core

/**
 * 自动输入的一步，内容完全由用户自定义。
 *
 * @param value     出现选择提示时要写入 PTY 的内容，可以是数字（"3"），也可以是别的（"y"、"1 3"…）。
 * @param maxOption 检测用的“提示范围”：菜单里的编号最大值（5 = 1~5，2 = 1~2）。
 *                  传 0 表示“任意”，不按编号上限过滤。它只影响**什么时候**自动输入，不影响输入内容。
 */
data class KernelInputStep(
    val value: String = "",
    val maxOption: Int = 0
) {
    /** 内容为空视为“不设置”，这一步（以及它后面的步骤）不会被自动输入。 */
    val enabled: Boolean
        get() = value.isNotBlank()
}

/**
 * 内核脚本第一次运行时会让用户选编号（例如 1~5，然后是 1~2、1~2）。
 *
 * 这个类盯着终端输出，按顺序在每次出现选择提示时把配置好的内容写进 PTY。
 * 回答完最后一步后就彻底不再插手，用户仍然可以照旧手动输入。
 *
 * **修复点**：原实现的菜单判定是「窗口里出现 ≥2 行 `1. xxx` `2. xxx`」就触发，
 * 而内核脚本开头打印的设备信息几乎必然有 `1. 处理器: …` `2. 内存: …` 这种行，
 * 于是第一步答案在内核还没问的时候就被打了进去。现在改为：
 *  - 必须有明确的询问语（请选择 / 请输入 / Select / Option / choice）**或**
 *    编号**从 1 起连续出现**且带着菜单常用的括号样式；
 *  - 只在“光标停在行尾等输入”（输出不以换行结尾）时才触发；
 *  - 检测到 `已选择 / 正在执行 / done` 之类“已经在干活”的标志后，本次会话不再触发。
 */
class KernelAutoInput(private val steps: List<KernelInputStep>) {

    private val window = StringBuilder()
    private var index = 0

    /** 已经自动回答过几步。 */
    val answeredCount: Int
        get() = index

    /** 所有步骤都回答完了。 */
    val finished: Boolean
        get() = index >= steps.size

    /**
     * 喂入一段新的终端输出（建议传去掉 ANSI 转义后的文本）。
     * 需要自动输入时返回刚刚回答的那一步，否则返回 null。
     */
    fun onOutput(text: String): KernelInputStep? {
        if (finished || text.isEmpty()) return null

        window.append(text)
        if (window.length > MaxWindowLength) {
            window.delete(0, window.length - MaxWindowLength)
        }

        // 已经进入执行阶段：不再猜测菜单，避免把答案打进内核正在干活的输出里。
        if (RunningMarkerRegex.containsMatchIn(window)) return null

        val step = steps[index]
        if (!looksLikeSelectionPrompt(window, step.maxOption)) return null

        // 回答完就清空窗口，否则上一条提示留着会把下一步一起触发。
        window.clear()
        index++
        return step
    }

    private fun looksLikeSelectionPrompt(text: CharSequence, maxOption: Int): Boolean {
        // 询问式提示：有明确的问询词，并且光标停在行尾等输入。
        val waitingForInput = !text.endsWith("\n") && !text.endsWith("\r\n")
        val hasKeyword = KeywordRegex.containsMatchIn(text)

        // 菜单式提示：编号从 1 起**连续**出现，且行首是 `1.` `2)` 这类写法。
        // 先按本步的提示上限过滤，屏幕上的其它列表（比如设备信息里的 1~9 条）才不会干扰。
        val limit = if (maxOption in 1..9) maxOption else 9
        val numbered = OptionLineRegex.findAll(text)
            .map { it.groupValues[1].toInt() }
            .filter { it in 1..limit }
            .distinct()
            .sorted()
            .toList()
        val minCount = if (maxOption in 1..9) minOf(maxOption, 2) else 2
        val contiguousFromOne = numbered.isNotEmpty() &&
            numbered.first() == 1 &&
            numbered.withIndex().all { (i, n) -> n == i + 1 } &&
            numbered.size >= minCount

        if (hasKeyword && waitingForInput) return true
        if (hasKeyword && contiguousFromOne && numbered.size >= 2) return true
        return false
    }

    private companion object {
        /** 只保留最近这么多个字符，够覆盖一屏提示，又不会无限增长。 */
        const val MaxWindowLength = 4000

        /** 行首的 “1.” “2)” “3、” “4：” “5）” 这类选项标记。 */
        val OptionLineRegex = Regex("(?m)^\\s*([1-9])\\s*[.、)）:：]")

        /** 常见询问用词。 */
        val KeywordRegex = Regex(
            "请选择|请输[入择]|选择一项|Select|Choice|Option|Enter|Choice number",
            RegexOption.IGNORE_CASE
        )

        /** 出现这些说明内核已经在执行，不要再触发自动输入。 */
        val RunningMarkerRegex = Regex(
            "已选择|正在执行|执行中|Executing|flashing",
            RegexOption.IGNORE_CASE
        )
    }
}
