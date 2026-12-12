package com.linguareader.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.text.NumberFormat

private val playbackRates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

@Composable
internal fun DesktopPlaybackRateControls(speechRate: Float, onRateChange: (Float) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("倍速 ${format.format(speechRate)}×")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (rate in playbackRates) {
                DropdownMenuItem(
                    text = { Text("${format.format(rate)}×") },
                    onClick = { onRateChange(rate); expanded = false }
                )
            }
        }
    }
}
