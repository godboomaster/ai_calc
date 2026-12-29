package com.smartcalc.app.data.history

/** Keep the original history snapshot intact, including the indices used for plot notes. */
internal class SolutionVersion(original: Solution, model: Boolean) {
    val pair = original.parallelAnswers
    val showModel = pair != null && model
    val stepOffset = if (showModel) original.calculatorStepCount() else 0
    val solution = if (pair == null) original else {
        val name = if (showModel) pair.modelName else "Калькулятор"
        val steps = if (showModel) original.steps.drop(stepOffset) else original.steps.take(original.calculatorStepCount())
        original.copy(
            steps = steps.map { step ->
                step.copy(title = if (step.title == name) "" else step.title.removePrefix("$name · "))
            },
            answer = if (showModel) pair.model else pair.calculator,
            agentReport = if (showModel) original.agentReport else null,
            parallelAnswers = null,
        )
    }
}

internal fun Solution.calculatorStepCount(): Int {
    val pair = parallelAnswers ?: return steps.size
    // Older versions only stored the source in the step title.
    return pair.calculatorStepCount?.coerceIn(0, steps.size)
        ?: steps.takeWhile { it.title == "Калькулятор" || it.title.startsWith("Калькулятор · ") }.size
}

/** A compact card should not paste two multi-line answers into one formula. */
internal val Solution.answerPreview: String
    get() = parallelAnswers?.takeIf { followUps.isEmpty() }?.let { "Калькулятор и ${it.modelName} · два решения" }
        ?: "= $latestAnswer"
