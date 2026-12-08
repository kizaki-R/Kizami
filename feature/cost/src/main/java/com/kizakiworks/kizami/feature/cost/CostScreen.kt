package com.kizakiworks.kizami.feature.cost

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kizakiworks.kizami.core.designsystem.R as DsR
import com.kizakiworks.kizami.core.designsystem.component.BrandDot
import com.kizakiworks.kizami.core.designsystem.component.DonutChart
import com.kizakiworks.kizami.core.designsystem.component.DonutSegment
import com.kizakiworks.kizami.core.designsystem.component.GaugeIcons
import com.kizakiworks.kizami.core.designsystem.component.GaugeSurface
import com.kizakiworks.kizami.core.designsystem.component.PillSegmented
import com.kizakiworks.kizami.core.designsystem.component.Tag
import com.kizakiworks.kizami.core.designsystem.format.formatUsd
import com.kizakiworks.kizami.core.designsystem.theme.GaugeTheme
import com.kizakiworks.kizami.core.model.PlanTemplate
import com.kizakiworks.kizami.core.model.PriceConfidence
import com.kizakiworks.kizami.core.model.ProviderCatalog
import com.kizakiworks.kizami.core.model.ProviderId
import java.util.Locale

/**
 * 分頁共用的水平溝寬(C 稿 16dp)。只由 LazyColumn 的 contentPadding 給一次,
 * 標題、小標與卡片內文都不再各自補 4/6dp——那種各補各的做法會讓同一畫面裡
 * 每一段文字的左邊界都差幾 dp,看得出來但說不上來哪裡怪。
 */
private val Gutter = 16.dp

/** 方案 ≤ 這個數量用 PillSegmented(一排塞得下);超過就改橫向捲動的 chip。 */
private const val MAX_SEGMENTED_PLANS = 4

@Composable
fun CostScreen(
    state: CostUiState,
    onChoosePlan: (ProviderId, PlanTemplate) -> Unit,
    onRemovePlan: (ProviderId) -> Unit,
    onSetBillingDay: (ProviderId, Int?) -> Unit = { _, _ -> },
    onSetPrice: (ProviderId, Double) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val statusInset = WindowInsets.statusBars.asPaddingValues()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Gutter,
            end = Gutter,
            top = statusInset.calculateTopPadding() + 20.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "title") {
            Text(
                text = stringResource(R.string.cost_title),
                style = typography.screenTitle,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        item(key = "total") {
            SummaryCard(state)
        }

        item(key = "plansHeader") {
            Text(
                stringResource(R.string.cost_section_plans),
                style = typography.bodyMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }

        items(state.rows.size, key = { "plan_${state.rows[it].provider.key}" }) { index ->
            PlanCard(state.rows[index], onChoosePlan, onRemovePlan, onSetBillingDay, onSetPrice)
        }

        item(key = "note") {
            Text(
                stringResource(R.string.cost_pricing_note, state.pricingGeneratedAt),
                style = typography.micro.copy(fontWeight = FontWeight.Medium),
                color = colors.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

/** 總覽卡:甜甜圈(中間是總額)+ 右邊圖例。沒有訂閱 → 只有底軌、圖例空著。 */
@Composable
private fun SummaryCard(state: CostUiState) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    val active = state.rows.mapNotNull { row ->
        row.subscription?.takeIf { it.enabled }?.let { row to it }
    }
    val total = formatUsd(state.monthlyTotalUsd)

    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            DonutChart(
                segments = active.map { (row, sub) ->
                    DonutSegment(sub.monthlyPriceUsd, Color(ProviderCatalog.brand(row.provider).dotColor))
                },
                size = 160.dp,
                stroke = 18.dp,
                contentDescription = stringResource(R.string.cost_total_label) + " " + total
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.cost_total_label),
                        style = typography.micro.copy(fontWeight = FontWeight.Bold),
                        color = colors.textSecondary
                    )
                    Text(
                        total,
                        style = typography.metric.copy(fontSize = 26.sp, lineHeight = 30.sp),
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                    Text(
                        stringResource(R.string.cost_per_month),
                        style = typography.micro,
                        color = colors.textSecondary
                    )
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                active.forEach { (row, sub) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        BrandDot(Color(ProviderCatalog.brand(row.provider).dotColor), size = 8.dp)
                        Text(
                            row.displayName,
                            style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            formatUsd(sub.monthlyPriceUsd),
                            style = typography.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = colors.textPrimary,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    stringResource(R.string.cost_active_count, state.activeCount),
                    style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun PlanCard(
    row: SubscriptionRow,
    onChoosePlan: (ProviderId, PlanTemplate) -> Unit,
    onRemovePlan: (ProviderId) -> Unit,
    onSetBillingDay: (ProviderId, Int?) -> Unit,
    onSetPrice: (ProviderId, Double) -> Unit
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    var expanded by remember { mutableStateOf(false) }
    val brand = ProviderCatalog.brand(row.provider)
    val sub = row.subscription
    // 收合時整列看起來就是一列字,沒有任何東西說「這裡可以按」。
    // 會轉的 chevron 同時交代了「可展開」和「現在是開的」,比純靠猜好
    val chevronTurn by animateFloatAsState(if (expanded) 180f else 0f, tween(220), label = "planChevron")
    val lowConfidence = sub != null &&
        row.templates.firstOrNull { it.planId == sub.planId }?.confidence == PriceConfidence.LOW

    val subtitle = buildString {
        append(sub?.planName ?: stringResource(R.string.cost_no_plan))
        if (sub?.billingDay != null) {
            append(" · ")
            append(stringResource(R.string.cost_billing_day_monthly, sub.billingDay!!))
        }
        if (lowConfidence) {
            append(" · ")
            append(stringResource(DsR.string.ds_reference_price))
        }
    }

    GaugeSurface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BrandDot(Color(brand.dotColor), size = 9.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(brand.displayName, style = typography.bodyMedium, color = colors.textPrimary)
                    Text(
                        text = subtitle,
                        style = typography.micro.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = sub?.let { formatUsd(it.monthlyPriceUsd) } ?: "—",
                    style = typography.metricSmall.copy(fontSize = 17.sp),
                    color = if (sub != null) colors.textPrimary else colors.textTertiary
                )
                Icon(
                    imageVector = GaugeIcons.ChevronDown,
                    // 展開後方案就在畫面上了,再念一次「展開方案」等於騙讀屏使用者還有東西沒開
                    contentDescription = if (expanded) null else stringResource(R.string.cost_plan_expand),
                    modifier = Modifier
                        .padding(start = 10.dp)
                        .size(16.dp)
                        .rotate(chevronTurn),
                    tint = colors.textSecondary
                )
            }

            AnimatedVisibility(expanded) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PlanPicker(row, onChoosePlan, onRemovePlan)

                    if (sub != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PriceTile(
                                planId = sub.planId,
                                price = sub.monthlyPriceUsd,
                                onCommit = { onSetPrice(row.provider, it) },
                                modifier = Modifier.weight(1f)
                            )
                            BillingDayTile(
                                day = sub.billingDay,
                                onChange = { onSetBillingDay(row.provider, it) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 方案選擇。≤ 4 個用 PillSegmented(整寬、等分);超過就改橫向捲動的玻璃 chip。
 * 兩種都是**再點一次已選的方案 = 退訂**。獨立的「移除」鈕跟方案鈕長得一模一樣,
 * 排在同一列只會讓人誤按;取消選取本來就該由選取那顆自己負責。
 */
@Composable
private fun PlanPicker(
    row: SubscriptionRow,
    onChoosePlan: (ProviderId, PlanTemplate) -> Unit,
    onRemovePlan: (ProviderId) -> Unit
) {
    val selectedId = row.subscription?.planId
    val pick: (PlanTemplate) -> Unit = { template ->
        if (template.planId == selectedId) onRemovePlan(row.provider) else onChoosePlan(row.provider, template)
    }

    if (row.templates.size <= MAX_SEGMENTED_PLANS) {
        PillSegmented(
            options = row.templates.map { it.displayName },
            selectedIndex = row.templates.indexOfFirst { it.planId == selectedId },
            onSelect = { pick(row.templates[it]) },
            modifier = Modifier.fillMaxWidth()
        )
    } else {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            row.templates.forEach { template ->
                PlanChip(template, selected = template.planId == selectedId, onClick = { pick(template) })
            }
        }
    }
}

/**
 * 覆寫月費。內建價格表是打包當下的靜態快照,遇到區域定價、含稅金額或年繳攤提就會對不上,
 * 而這個數字直接決定畫面最上方的總額——顯示一個使用者明知是錯的總額,比讓他自己改還糟。
 */
@Composable
private fun PriceTile(
    planId: String,
    price: Double,
    onCommit: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography
    // key 用 planId:換方案要帶出新方案的價格,但打字途中(planId 不變)不能被寫回的值蓋掉游標
    var text by remember(planId) { mutableStateOf(String.format(Locale.US, "%.2f", price)) }

    SubTile(modifier) {
        Text(
            text = stringResource(R.string.cost_price_label),
            style = typography.micro.copy(fontWeight = FontWeight.Bold),
            color = colors.textSecondary
        )
        Row(
            modifier = Modifier.heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$", style = typography.metricSmall, color = colors.textPrimary)
            Spacer(Modifier.width(2.dp))
            BasicTextField(
                value = text,
                onValueChange = { raw ->
                    // 只收數字和一個小數點:讓 "12.3.4" 或負號進到總額裡,整個畫面就開始說謊
                    val cleaned = raw.filter { it.isDigit() || it == '.' }
                    if (cleaned.count { it == '.' } <= 1 && cleaned.length <= 7) {
                        text = cleaned
                        cleaned.toDoubleOrNull()?.let(onCommit)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = typography.metricSmall.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text("0", style = typography.metricSmall, color = colors.textTertiary)
                        }
                        inner()
                    }
                }
            )
        }
    }
}

/**
 * 扣款日。用加減鈕而不是月曆:使用者知道自己的扣款日是幾號,
 * 為了輸入一個 1–31 的數字彈出整個月曆是殺雞用牛刀。
 * 「清除」放在小標題右邊,設了日期才出現——不設扣款日是合法狀態,必須有路走回去。
 */
@Composable
private fun BillingDayTile(day: Int?, onChange: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val colors = GaugeTheme.colors
    val typography = GaugeTheme.typography

    SubTile(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.cost_billing_day),
                style = typography.micro.copy(fontWeight = FontWeight.Bold),
                color = colors.textSecondary,
                modifier = Modifier.weight(1f)
            )
            if (day != null) {
                Text(
                    text = stringResource(R.string.cost_billing_day_clear),
                    style = typography.micro.copy(fontWeight = FontWeight.Bold),
                    color = colors.textSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onChange(null) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        if (day == null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 28.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(role = Role.Button) { onChange(1) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(R.string.cost_billing_day_set),
                    style = typography.micro.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StepperButton(
                    label = "−",
                    description = stringResource(R.string.cost_billing_day_earlier),
                    size = 28.dp
                ) { onChange(if (day <= 1) 31 else day - 1) }
                Text(
                    text = stringResource(R.string.cost_billing_day_value, day),
                    style = typography.body.copy(fontWeight = FontWeight.ExtraBold),
                    color = colors.textPrimary
                )
                StepperButton(
                    label = "+",
                    description = stringResource(R.string.cost_billing_day_later),
                    size = 28.dp
                ) { onChange(if (day >= 31) 1 else day + 1) }
            }
        }
    }
}

/** 方案卡展開後的小格:White 8% 底、圓角 16。 */
@Composable
private fun SubTile(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        content()
    }
}

@Composable
private fun StepperButton(
    label: String,
    description: String,
    size: Dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = GaugeTheme.typography.body, color = GaugeTheme.colors.textPrimary)
    }
}

/** 超過 4 個方案時的玻璃 chip。選中 = 白底 + 勾,「再點一次取消」才不是隱形的操作。 */
@Composable
private fun PlanChip(template: PlanTemplate, selected: Boolean, onClick: () -> Unit) {
    val colors = GaugeTheme.colors

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) colors.accent else colors.glass)
            .border(1.dp, if (selected) Color.Transparent else Color.White.copy(alpha = 0.18f), CircleShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(GaugeIcons.Check, null, Modifier.size(12.dp), tint = colors.onAccent)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = "${template.displayName} · ${formatUsd(template.monthlyUsd)}",
            style = GaugeTheme.typography.caption.copy(
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold
            ),
            color = if (selected) colors.onAccent else colors.textPrimary
        )
        // 來源衝突的價格要標出來,不能讓使用者以為這是官方數字
        if (template.confidence == PriceConfidence.LOW) {
            Spacer(Modifier.width(6.dp))
            Tag(
                stringResource(DsR.string.ds_reference_price),
                tint = if (selected) colors.onAccent else colors.warn
            )
        }
    }
}
