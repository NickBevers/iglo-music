package com.nickbevers.iglomusic.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nickbevers.iglomusic.R

@OptIn(ExperimentalTextApi::class)
private val headingFamily = FontFamily(
    Font(
        R.font.plus_jakarta_sans,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        R.font.plus_jakarta_sans,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
    Font(
        R.font.plus_jakarta_sans,
        weight = FontWeight.ExtraBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(800)),
    ),
)

internal val igloTypography = Typography(
    displayLarge = heading(28, FontWeight.ExtraBold),
    displayMedium = heading(28, FontWeight.ExtraBold),
    displaySmall = heading(28, FontWeight.ExtraBold),
    headlineLarge = heading(24, FontWeight.Bold),
    headlineMedium = heading(20, FontWeight.Bold),
    headlineSmall = heading(20, FontWeight.Bold),
    titleLarge = heading(16, FontWeight.SemiBold),
    titleMedium = heading(16, FontWeight.SemiBold),
    titleSmall = heading(16, FontWeight.SemiBold),
    bodyLarge = text(16),
    bodyMedium = text(14),
    bodySmall = text(14),
    labelLarge = text(14, FontWeight.Medium),
    labelMedium = text(14, FontWeight.Medium),
    labelSmall = text(12, FontWeight.Medium),
)

private fun heading(size: Int, weight: FontWeight) = text(size, weight).copy(fontFamily = headingFamily)

private fun text(size: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.Default,
    fontSize = size.sp,
    fontWeight = weight,
    lineHeight = (size * 1.5).sp,
)
