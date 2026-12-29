package com.smartcalc.app.data.session

import com.smartcalc.app.data.history.Solution
import com.smartcalc.app.data.history.SolutionVersion
import com.smartcalc.app.data.history.calculatorStepCount

/** Восстановление использует только ссылки на существующие записи истории. */
internal fun SessionState.restoredFor(history: List<Solution>): SessionState {
    val state = normalizeSessionState(this)
    val original = history.firstOrNull { it.id == state.reading.solutionId }
    val calculator = if (original != null && state.calculator.followUpSolutionId == original.id) {
        state.calculator
    } else {
        state.calculator.copy(followUpDraft = "", followUpSolutionId = null)
    }
    if (original == null) return state.copy(calculator = calculator, reading = ReadingSession(), unread = false)
    val saved = state.reading
    if (saved.followUpCount != original.followUps.size) {
        return state.copy(calculator = calculator, reading = saved.forSolution(original))
    }
    // In the old combined step list, e.g. step 5 after 3 calculator steps was model step 2.
    val reading = if (original.parallelAnswers != null && saved.showModel == null && original.followUps.isEmpty()) {
        val split = original.calculatorStepCount()
        val model = saved.target == ReadingTarget.STEP && saved.selectedStep in split until original.steps.size
        val step = if (model) saved.selectedStep - split else saved.selectedStep
        ReadingSession(original.id, target = saved.target, selectedStep = step, showModel = model)
    } else saved
    val solution = SolutionVersion(original, reading.showModel == true).solution
    val itemCount = 3 + (if (solution.hasCaption) 1 else 0) +
        solution.steps.size + solution.followUps.sumOf { it.steps.size + 2 }
    val position = reading.solutionScroll?.let {
        val index = it.index.coerceIn(0, itemCount - 1)
        ListPosition(index, if (index == it.index) it.offset else 0)
    }
    return state.copy(
        calculator = calculator,
        reading = reading.forSolution(original).copy(
            collapsedBlocks = reading.collapsedBlocks.intersect(solution.blockIds()),
            // Index after the last step is the answer, including index 0 for a response without steps.
            selectedStep = reading.selectedStep.coerceIn(0, solution.latestSteps.size),
            stepScroll = reading.stepScroll.filterKeys { it in 0..solution.latestSteps.size },
            solutionScroll = position,
        ),
    )
}
