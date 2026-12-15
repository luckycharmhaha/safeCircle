package com.safecircle.app.ui.fakecall

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safecircle.app.data.Caller
import com.safecircle.app.data.FakeCallers
import kotlinx.coroutines.delay

private val Background = Brush.verticalGradient(listOf(Color(0xFF1B2735), Color(0xFF090A0F)))
private val AnswerGreen = Color(0xFF2EB85C)
private val DeclineRed = Color(0xFFE5484D)
private val Dim = Color(0xFFB8C0CC)

@Composable
fun RingingScreen(caller: Caller, onAnswer: () -> Unit, onDecline: () -> Unit) {
    CallLayout(caller, subtitle = "Incoming call") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundButton(Icons.Filled.CallEnd, "Decline", DeclineRed, onDecline)
            RoundButton(Icons.Filled.Call, "Answer", AnswerGreen, onAnswer)
        }
    }
}

@Composable
fun InCallScreen(
    caller: Caller,
    answeredAt: Long,
    muted: Boolean,
    speakerOn: Boolean,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onEnd: () -> Unit,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(1_000); now = System.currentTimeMillis() }
    }
    CallLayout(caller, subtitle = FakeCallers.formatDuration((now - answeredAt) / 1000)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ToggleButton(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, "Mute", muted, onMute)
            ToggleButton(Icons.Filled.Dialpad, "Keypad", false) {}
            ToggleButton(Icons.Filled.VolumeUp, "Speaker", speakerOn, onSpeaker)
        }
        Spacer(Modifier.height(40.dp))
        RoundButton(Icons.Filled.CallEnd, "End", DeclineRed, onEnd)
    }
}

/** Caller name and initial at the top, [buttons] at the bottom. */
@Composable
private fun CallLayout(caller: Caller, subtitle: String, buttons: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Background).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        Box(
            Modifier.size(112.dp).background(Color(0xFF3A4A5E), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(caller.name.take(1), color = Color.White, fontSize = 48.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(24.dp))
        Text(caller.name, color = Color.White, fontSize = 34.sp)
        Spacer(Modifier.height(8.dp))
        Text("Mobile", color = Dim, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = Dim, fontSize = 16.sp)
        Spacer(Modifier.weight(1f))
        buttons()
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(72.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White),
        ) { Icon(icon, contentDescription = label, modifier = Modifier.size(32.dp)) }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Dim, fontSize = 14.sp)
    }
}

@Composable
private fun ToggleButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(64.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (on) Color.White else Color(0x33FFFFFF),
                contentColor = if (on) Color.Black else Color.White,
            ),
        ) { Icon(icon, contentDescription = label) }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Dim, fontSize = 14.sp)
    }
}
