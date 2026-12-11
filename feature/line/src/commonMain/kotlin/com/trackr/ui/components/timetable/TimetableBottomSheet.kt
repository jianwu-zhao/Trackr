package com.trackr.ui.components.timetable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trackr.core.designsystem.component.TrackrBottomSheet
import com.trackr.core.designsystem.resources.Res
import com.trackr.core.designsystem.resources.action_close
import com.trackr.core.designsystem.resources.ic_clock
import com.trackr.core.designsystem.resources.ic_close
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.LineTimetable
import com.trackr.feature.line.resources.Res as LineRes
import com.trackr.feature.line.resources.line_timetable_interval_minutes
import com.trackr.feature.line.resources.line_timetable_intervals
import com.trackr.feature.line.resources.line_timetable_next
import com.trackr.feature.line.resources.line_timetable_planned
import com.trackr.feature.line.resources.line_timetable_predicted
import com.trackr.feature.line.resources.line_timetable_terminals
import com.trackr.feature.line.resources.line_timetable_title
import com.trackr.feature.line.resources.line_timetable_today_count
import com.trackr.feature.line.resources.line_timetable_yesterday
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource

/**
 * 发车时刻表 BottomSheet 弹窗（基于 TrackrBottomSheet 统一规范封装）
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TimetableBottomSheet(
    timetable: LineTimetable,
    line: BusLineDirection?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    TrackrBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = stringResource(LineRes.string.line_timetable_title, line?.name ?: timetable.lineName),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(LineRes.string.line_timetable_terminals, line?.startStop ?: "", line?.endStop ?: ""),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(imageVector = vectorResource(Res.drawable.ic_close), contentDescription = stringResource(Res.string.action_close))
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 下一班发车提示
            if (!timetable.nextDeparture.isNullOrEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = vectorResource(Res.drawable.ic_clock),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(LineRes.string.line_timetable_next, timetable.nextDeparture.toString(), timetable.nextDepartureSource ?: stringResource(LineRes.string.line_timetable_predicted)),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 发车分块间隔（如高峰 8 分钟，平峰 15 分钟）
            if (timetable.segments.isNotEmpty()) {
                Text(
                    text = stringResource(LineRes.string.line_timetable_intervals),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                timetable.segments.forEach { seg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${seg.fromTime} – ${seg.toTime}", fontSize = 13.sp)
                        Text(
                            text = run {
                                if (seg.peakLabel.isNotEmpty()) {
                                    seg.peakLabel
                                } else if (seg.intervalTips.isNotEmpty()) {
                                    seg.intervalTips
                                } else {
                                    val derived = if (seg.intervalMinutes > 0) seg.intervalMinutes else deriveIntervalMinutes(seg.departures)
                                    if (derived > 0) stringResource(LineRes.string.line_timetable_interval_minutes, derived)
                                    else stringResource(LineRes.string.line_timetable_planned)
                                }
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 今日计划班次
            if (timetable.todayDepartures.isNotEmpty()) {
                Text(
                    text = stringResource(LineRes.string.line_timetable_today_count, timetable.todayDepartures.size),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    timetable.todayDepartures.forEach { time ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = time,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // 昨日实际班次回落
            if (timetable.yesterdayDepartures.isNotEmpty() && timetable.todayDepartures.isEmpty()) {
                Text(
                    text = stringResource(LineRes.string.line_timetable_yesterday),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    timetable.yesterdayDepartures.forEach { time ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = time,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (timetable.depDesc.isNotEmpty()) {
                Text(
                    text = timetable.depDesc,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}


private fun deriveIntervalMinutes(departures: List<String>): Int {
    val mins = departures.mapNotNull { t ->
        val parts = t.trim().split(":")
        if (parts.size < 2) null else {
            val h = parts[0].toIntOrNull() ?: return@mapNotNull null
            val m = parts[1].trim().take(2).toIntOrNull() ?: return@mapNotNull null
            h * 60 + m
        }
    }.sorted()
    if (mins.size < 2) return -1
    val diffs = mins.zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
    if (diffs.isEmpty()) return -1
    return diffs[diffs.size / 2]
}
