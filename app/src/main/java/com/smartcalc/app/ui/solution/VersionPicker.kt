package com.smartcalc.app.ui.solution

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.smartcalc.app.data.history.SolutionVersion

@Composable
internal fun VersionPicker(version: SolutionVersion, onSelect: (Boolean) -> Unit) {
    val pair = version.pair ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !version.showModel, onClick = { onSelect(false) }, label = { Text("Калькулятор") })
        FilterChip(selected = version.showModel, onClick = { onSelect(true) }, label = { Text(pair.modelName) })
    }
}
