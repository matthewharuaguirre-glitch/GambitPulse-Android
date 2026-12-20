package com.gambitpulse.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gambitpulse.core.domain.PersonalityProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalitySelector(
    profiles: List<PersonalityProfile>,
    selected: PersonalityProfile,
    onSelect: (PersonalityProfile) -> Unit
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("GambitPulse") }) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("Choose your playing style", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text("Phase 1 foundation • engine capability is verified separately")
            Spacer(Modifier.height(12.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(profiles, key = { it.id.name }) { profile ->
                    Card(
                        onClick = { onSelect(profile) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (profile == selected)
                                MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(profile.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(profile.description, style = MaterialTheme.typography.bodySmall)
                            }
                            RadioButton(selected == profile, onClick = { onSelect(profile) })
                        }
                    }
                }
            }
        }
    }
}
