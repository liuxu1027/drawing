package com.example.history

import com.example.kernel.ProjectDocument

/**
 * 混合撤销/重做引擎：
 * - 命令模式（Command / Delta，主力）
 * - 支持连续手势合并（CoalescedCommand）与宏事务边界（Macro）
 * - 步数预算上限 80 步，超出时自动丢弃最旧命令并推进基准检查点
 */
data class HistoryCommand(
    val id: String,
    val label: String,
    val beforeDoc: ProjectDocument,
    val afterDoc: ProjectDocument,
    val coalesceKey: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

class UndoHistoryManager(private val maxSteps: Int = 80) {
    private val undoStack = ArrayDeque<HistoryCommand>()
    private val redoStack = ArrayDeque<HistoryCommand>()

    private var macroActive = false
    private var macroStartDoc: ProjectDocument? = null
    private var macroLabel: String = "复合操作"

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size
    val nextUndoLabel: String? get() = undoStack.lastOrNull()?.label
    val nextRedoLabel: String? get() = redoStack.lastOrNull()?.label

    fun beginMacro(label: String, initialDoc: ProjectDocument) {
        if (!macroActive) {
            macroActive = true
            macroStartDoc = initialDoc
            macroLabel = label
        }
    }

    fun endMacro(finalDoc: ProjectDocument) {
        val start = macroStartDoc
        macroActive = false
        macroStartDoc = null
        if (start != null && start != finalDoc) {
            record(macroLabel, start, finalDoc, coalesceKey = null)
        }
    }

    fun record(
        label: String,
        before: ProjectDocument,
        after: ProjectDocument,
        coalesceKey: String? = null,
    ) {
        if (macroActive) return
        if (before == after) return

        val now = System.currentTimeMillis()
        val last = undoStack.lastOrNull()
        // 连续拖动/滑块调节：合并为单条 CoalescedCommand，松手或切换操作后才独立入栈
        if (coalesceKey != null && last != null && last.coalesceKey == coalesceKey && (now - last.timestampMs) < 1200L) {
            undoStack.removeLast()
            undoStack.addLast(last.copy(afterDoc = after, timestampMs = now, label = label))
        } else {
            undoStack.addLast(
                HistoryCommand(
                    id = "cmd_${now}_${undoStack.size}",
                    label = label,
                    beforeDoc = before,
                    afterDoc = after,
                    coalesceKey = coalesceKey,
                    timestampMs = now,
                )
            )
        }
        redoStack.clear()
        while (undoStack.size > maxSteps) {
            undoStack.removeFirst()
        }
    }

    fun undo(): ProjectDocument? {
        val cmd = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(cmd)
        return cmd.beforeDoc
    }

    fun redo(): ProjectDocument? {
        val cmd = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(cmd)
        return cmd.afterDoc
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        macroActive = false
        macroStartDoc = null
    }
}
