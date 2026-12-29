package com.lntano.coredeck.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lntano.coredeck.R

enum class DeckTab(
    val route: String,
    @param:StringRes val labelRes: Int,
    val vectorIcon: ImageVector? = null,
    @param:DrawableRes val drawableIcon: Int? = null
) {
    OVERVIEW("overview", R.string.nav_overview, vectorIcon = Icons.Rounded.Home),
    ADDONS("addons", R.string.nav_addons, drawableIcon = R.drawable.ic_nav_addons),
    ACCESS("access", R.string.nav_access, drawableIcon = R.drawable.ic_nav_access),
    TOOLS("tools", R.string.nav_tools, vectorIcon = Icons.Rounded.Build)
}

/**
 * 底部悬浮胶囊导航栏（仅使用 Surface shadowElevation，避免未裁切 Modifier.shadow 灰斑）。
 */
@Composable
fun FloatingPillNavBar(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val motionScheme = MaterialTheme.motionScheme
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            tonalElevation = 0.dp
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .animateContentSize(animationSpec = motionScheme.fastSpatialSpec()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DeckTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val scaleState = animateFloatAsState(
                        targetValue = if (selected) 1.0f else 0.94f,
                        animationSpec = motionScheme.fastSpatialSpec(),
                        label = "navScale"
                    )
                    val pillBgState = animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        animationSpec = motionScheme.fastEffectsSpec(),
                        label = "navBg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = motionScheme.fastEffectsSpec(),
                        label = "navContent"
                    )
                    Row(
                        modifier = Modifier
                            .graphicsLayer {
                                val s = scaleState.value
                                scaleX = s
                                scaleY = s
                            }
                            .clip(CircleShape)
                            .drawBehind { drawRect(pillBgState.value) }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(tab) }
                            .padding(horizontal = if (selected) 16.dp else 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TabIcon(tab = tab, tint = contentColor)
                        AnimatedVisibility(
                            visible = selected,
                            enter = expandHorizontally(motionScheme.fastSpatialSpec()) + fadeIn(motionScheme.fastEffectsSpec()),
                            exit = shrinkHorizontally(motionScheme.fastSpatialSpec()) + fadeOut(motionScheme.fastEffectsSpec())
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(tab.labelRes),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = contentColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 宽屏 / 平板自适应左侧 NavigationRail */
@Composable
fun DeckNavigationRail(
    currentTab: DeckTab,
    onSelect: (DeckTab) -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationRail(
        modifier = modifier.fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        DeckTab.entries.forEach { tab ->
            NavigationRailItem(
                selected = tab == currentTab,
                onClick = { onSelect(tab) },
                icon = { TabIcon(tab = tab, tint = MaterialTheme.colorScheme.onSurface) },
                label = {
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
            )
        }
    }
}

@Composable
private fun TabIcon(tab: DeckTab, tint: Color) {
    if (tab.vectorIcon != null) {
        Icon(
            imageVector = tab.vectorIcon,
            contentDescription = stringResource(tab.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    } else if (tab.drawableIcon != null) {
        Icon(
            painter = painterResource(tab.drawableIcon),
            contentDescription = stringResource(tab.labelRes),
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}
