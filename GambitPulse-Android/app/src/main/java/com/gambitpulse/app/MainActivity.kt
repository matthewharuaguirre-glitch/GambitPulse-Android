package com.gambitpulse.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import com.gambitpulse.core.domain.PersonalityProfiles
import com.gambitpulse.core.ui.PersonalitySelector

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface {
                    var selected by remember { mutableStateOf(PersonalityProfiles.normal) }
                    PersonalitySelector(
                        profiles = PersonalityProfiles.all,
                        selected = selected,
                        onSelect = { selected = it }
                    )
                }
            }
        }
    }
}
