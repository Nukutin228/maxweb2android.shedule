package com.example.ui.onboarding

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.DefaultPortalPresets

@Composable
fun OnboardingDialog(
    onComplete: (
        universityName: String,
        groupName: String,
        maxUsername: String,
        portalUrl: String
    ) -> Unit,
    onSkip: () -> Unit
) {
    var university by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var maxHandle by remember { mutableStateOf("") }
    var portalUrl by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text("Быстрая настройка профиля") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Укажите свой вуз и группу — расписание загрузится напрямую из MAX и сохранится в облаке.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DefaultPortalPresets.forEach { preset ->
                        FilterChip(
                            selected = university == preset.fullName,
                            onClick = {
                                university = preset.fullName
                                portalUrl = preset.portalUrl
                            },
                            label = { Text(preset.shortName) }
                        )
                    }
                }

                OutlinedTextField(
                    value = university,
                    onValueChange = { university = it.take(150) },
                    label = { Text("Университет") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = group,
                    onValueChange = { group = it.take(60) },
                    label = { Text("Учебная группа") },
                    placeholder = { Text("Например: С261-02") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = maxHandle,
                    onValueChange = { maxHandle = it.take(64) },
                    label = { Text("Ник в MAX (опционально)") },
                    placeholder = { Text("@username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onComplete(university, group, maxHandle, portalUrl)
                },
                modifier = Modifier.testTag("onboarding_finish_button")
            ) {
                Text("Готово")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onSkip,
                modifier = Modifier.testTag("onboarding_skip_button")
            ) {
                Text("Пропустить")
            }
        }
    )
}
