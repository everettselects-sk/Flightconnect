package com.flightconnect.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val Mint = Color(0xFF49E5A1)
private val Lavender = Color(0xFFAE8CFF)
private val RentalBlue = Color(0xFF61B9FF)
private val TileGridMaxWidth = 276.dp
private val TileGap = 12.dp
private enum class TileSymbol { WIFI, AIRPLANE, PORTAL, BLUETOOTH }

@Composable
fun TravelTileGrid(
    status: WifiServiceStatus,
    airplaneOn: Boolean,
    wifiEnabled: Boolean,
    connecting: Boolean,
    joinedWifiName: String?,
    connectedCarName: String?,
    onConnect: () -> Unit,
    onAirplane: () -> Unit,
    portalLabel: String?,
    portalEnabled: Boolean,
    onPortal: () -> Unit,
    onRentalCar: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val joined = status in setOf(WifiServiceStatus.WAITING_FOR_INTERNET,
        WifiServiceStatus.SIGN_IN_REQUIRED, WifiServiceStatus.ONLINE)
    val subtitle = when {
        connecting -> "Connecting · Tap to approve"
        status == WifiServiceStatus.ONLINE -> "Online"
        status == WifiServiceStatus.SIGN_IN_REQUIRED -> "Sign-in required"
        joined -> "Checking internet"
        !wifiEnabled -> "Turn on Wi-Fi"
        else -> "Tap to connect"
    }
    val wifiTitle = if (joined) joinedWifiName?.let { "Connected to $it" } ?: "Wi-Fi connected" else "Join Wi-Fi"
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = TileGridMaxWidth).fillMaxWidth()) {
            // Compact squares at normal font size; allow the labels to grow vertically.
            val tileHeight = (maxWidth - TileGap) / 2 * (fontScale / 1.15f).coerceAtLeast(1f)
            Column(verticalArrangement = Arrangement.spacedBy(TileGap)) {
                Row(Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                    DashboardTile(wifiTitle, subtitle, TileSymbol.WIFI,
                        Mint, joined, true, Modifier.weight(1f).fillMaxHeight().heightIn(min = tileHeight), onConnect)
                    DashboardTile(portalLabel ?: "Wi-Fi sign-in",
                        if (portalEnabled) "Open login page" else "Join Wi-Fi first",
                        TileSymbol.PORTAL, Lavender, true, portalEnabled,
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = tileHeight), onPortal, Lavender)
                }
                Row(Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                    DashboardTile(connectedCarName?.let { "Connected to $it" } ?: "Rental Car Bluetooth",
                        if (connectedCarName != null) "Bluetooth" else "Find my car", TileSymbol.BLUETOOTH,
                        RentalBlue, true, true,
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = tileHeight), onRentalCar, RentalBlue)
                    DashboardTile("Airplane Mode", if (airplaneOn) "On · Settings" else "Off · Settings",
                        TileSymbol.AIRPLANE, Lavender, airplaneOn, true,
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = tileHeight), onAirplane)
                }
            }
        }
    }
}

@Composable
private fun DashboardTile(
    title: String, subtitle: String, symbol: TileSymbol, accent: Color,
    active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit,
    activeFill: Color = Mint,
) {
    val foreground = if (active && enabled) Color(0xFF0B1020) else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics {
            role = Role.Button
            stateDescription = subtitle
        },
        shape = RoundedCornerShape(20.dp),
        color = if (active && enabled) activeFill else if (active) activeFill.copy(alpha = 0.18f) else Color.Transparent,
        contentColor = foreground,
        border = BorderStroke(if (active) 2.dp else 1.5.dp, if (active && enabled) activeFill else accent.copy(alpha = if (enabled) 0.85f else 0.35f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            TileIcon(symbol, if (active) foreground else accent, Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                color = foreground.copy(alpha = if (active) 0.85f else 0.75f))
        }
    }
}

/** Small vector icons keep the APK independent of a large icon font. */
@Composable
private fun TileIcon(symbol: TileSymbol, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val scale = size.minDimension / 48f
        fun point(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun plane() {
            val p = Path().apply {
                moveTo(22*scale, 3*scale); lineTo(26*scale, 3*scale)
                lineTo(28*scale, 19*scale); lineTo(44*scale, 29*scale)
                lineTo(44*scale, 33*scale); lineTo(27*scale, 28*scale)
                lineTo(27*scale, 39*scale); lineTo(33*scale, 43*scale)
                lineTo(33*scale, 46*scale); lineTo(24*scale, 43*scale)
                lineTo(15*scale, 46*scale); lineTo(15*scale, 43*scale)
                lineTo(21*scale, 39*scale); lineTo(21*scale, 28*scale)
                lineTo(4*scale, 33*scale); lineTo(4*scale, 29*scale)
                lineTo(20*scale, 19*scale); close()
            }
            drawPath(p, tint)
        }
        when (symbol) {
            TileSymbol.AIRPLANE -> plane()
            TileSymbol.PORTAL -> {
                drawCircle(tint, 18 * scale, point(24f, 24f), style = Stroke(3f * scale))
                drawOval(tint, topLeft = point(15f, 6f),
                    size = androidx.compose.ui.geometry.Size(18 * scale, 36 * scale),
                    style = Stroke(2.5f * scale))
                drawLine(tint, point(7f, 24f), point(41f, 24f), 2.5f * scale)
            }
            TileSymbol.BLUETOOTH -> {
                val rune = Path().apply {
                    moveTo(24 * scale, 6 * scale)
                    lineTo(35 * scale, 16 * scale)
                    lineTo(13 * scale, 35 * scale)
                    moveTo(13 * scale, 13 * scale)
                    lineTo(35 * scale, 32 * scale)
                    lineTo(24 * scale, 42 * scale)
                    lineTo(24 * scale, 6 * scale)
                }
                drawPath(rune, tint, style = Stroke(3.5f * scale, cap = StrokeCap.Round))
            }
            TileSymbol.WIFI -> {
                for (curve in listOf(listOf(5f, 17f, 24f, -1f, 43f, 17f),
                    listOf(12f, 25f, 24f, 13f, 36f, 25f),
                    listOf(19f, 33f, 24f, 28f, 29f, 33f))) {
                    val path = Path().apply {
                        moveTo(curve[0]*scale, curve[1]*scale)
                        quadraticBezierTo(curve[2]*scale, curve[3]*scale, curve[4]*scale, curve[5]*scale)
                    }
                    drawPath(path, tint, style = Stroke(3.5f*scale, cap = StrokeCap.Round))
                }
                drawCircle(tint, 2.5f*scale, point(24f, 41f))
            }
        }
    }
}
