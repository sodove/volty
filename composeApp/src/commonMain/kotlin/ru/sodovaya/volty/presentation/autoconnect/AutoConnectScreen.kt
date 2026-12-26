package ru.sodovaya.volty.presentation.autoconnect

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import volty.composeapp.generated.resources.ux_missing_device
import volty.composeapp.generated.resources.ux_missing_vehicle
import volty.composeapp.generated.resources.ux_failed
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.presentation.common.vehicleSourceLabel
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.autoconnect_cancel
import volty.composeapp.generated.resources.autoconnect_connect_now
import volty.composeapp.generated.resources.autoconnect_connected
import volty.composeapp.generated.resources.autoconnect_connecting
import volty.composeapp.generated.resources.autoconnect_failed
import volty.composeapp.generated.resources.autoconnect_found
import volty.composeapp.generated.resources.autoconnect_in_second
import volty.composeapp.generated.resources.autoconnect_in_seconds
import volty.composeapp.generated.resources.autoconnect_try_again
import volty.composeapp.generated.resources.no_battery

@Composable
fun AutoConnectScreen(component: AutoConnectComponent) {
    val state by component.state.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        when (state.phase) {
            AutoConnectComponent.Phase.Counting -> {
                CountdownRing(seconds = state.countdownSec)
                Spacer(Modifier.height(20.dp))
                Text(
                    text = stringResource(
                        Res.string.autoconnect_found,
                        state.vehicle?.name ?: stringResource(Res.string.no_battery)
                    ),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (state.countdownSec == 1)
                        stringResource(Res.string.autoconnect_in_second, state.countdownSec)
                    else
                        stringResource(Res.string.autoconnect_in_seconds, state.countdownSec),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                state.vehicle?.let { VehicleCard(name = it.name, sourceLabel = vehicleSourceLabel(it)) }
                Spacer(Modifier.height(20.dp))
                Button(onClick = component::onConnectNow) { Text(stringResource(Res.string.autoconnect_connect_now)) }
                TextButton(onClick = component::onCancel) { Text(stringResource(Res.string.autoconnect_cancel)) }
            }
            AutoConnectComponent.Phase.Connecting -> {
                CircularProgressIndicator(modifier = Modifier.size(80.dp))
                Spacer(Modifier.height(20.dp))
                Text(state.vehicle?.let { stringResource(Res.string.autoconnect_found, it.name) }
                    ?: stringResource(Res.string.autoconnect_connecting),
                    fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = component::onCancel) { Text(stringResource(Res.string.autoconnect_cancel)) }
            }
            AutoConnectComponent.Phase.Connected -> {
                Text(stringResource(Res.string.autoconnect_connected), fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
            }
            AutoConnectComponent.Phase.Failed -> {
                Text(
                    text = stringResource(Res.string.autoconnect_failed),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = connectionFailureText(state.failure),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = component::onRetry) { Text(stringResource(Res.string.autoconnect_try_again)) }
                TextButton(onClick = component::onCancel) { Text(stringResource(Res.string.autoconnect_cancel)) }
            }
        }
    }
}

@Composable
internal fun connectionFailureText(reason: String?): String = when (reason) {
    "Device not found" -> stringResource(Res.string.ux_missing_device)
    "Vehicle not found" -> stringResource(Res.string.ux_missing_vehicle)
    null, "Connection failed" -> stringResource(Res.string.ux_failed)
    else -> reason
}

@Composable
private fun CountdownRing(seconds: Int) {
    val transition = rememberInfiniteTransition(label = "ring")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(animation = tween(10000, easing = LinearEasing)),
        label = "rot"
    )
    val ringColor = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    Box(modifier = Modifier.size(110.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize().rotate(rotation)) {
            drawCircle(color = outline, style = Stroke(width = 4.dp.toPx()))
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 90f,
                useCenter = false,
                style = Stroke(width = 4.dp.toPx()),
                topLeft = Offset.Zero,
                size = Size(size.width, size.height)
            )
        }
        Text(
            text = "$seconds",
            fontSize = 28.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun VehicleCard(name: String, sourceLabel: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(14.dp, 22.dp, 14.dp, 22.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text("⚡", color = Color.White, fontSize = 16.sp)
        }
        Column {
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            // Drop the whole line when there is no nameable source, so the card
            // never shows a blank second row.
            sourceLabel?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimaryContainer) }
        }
    }
}
