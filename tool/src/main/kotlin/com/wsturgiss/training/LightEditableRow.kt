package com.wsturgiss.training

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeColors
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

private const val ROW_VERTICAL_PADDING_UNITS = 0.5f
private const val CONTENT_VERTICAL_PADDING_UNITS = 0.25f
private const val CONTENT_SPACING_UNITS = 0.25f
private const val EDIT_ICON_SIZE_UNITS = 2f

/** LightOS's editable row: label with optional super/subscript, pencil when [editable]. */
@Composable
internal fun LightEditableRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    superscript: String? = null,
    subscript: String? = null,
    lightenLabel: Boolean = false,
    editable: Boolean = true,
    onEdit: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = ROW_VERTICAL_PADDING_UNITS.gridUnitsAsDp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = CONTENT_VERTICAL_PADDING_UNITS.gridUnitsAsDp()),
        ) {
            if (superscript != null) {
                LightText(
                    text = superscript,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(bottom = CONTENT_SPACING_UNITS.gridUnitsAsDp()),
                )
            }
            LightText(text = label, variant = LightTextVariant.Copy, lighten = lightenLabel)
            if (subscript != null) {
                LightText(
                    text = subscript,
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    modifier = Modifier.padding(top = CONTENT_SPACING_UNITS.gridUnitsAsDp()),
                )
            }
        }
        if (editable) {
            LightIcon(
                icon = LightIcons.PENCIL,
                size = EDIT_ICON_SIZE_UNITS,
                contentDescription = "Edit $label",
                modifier = Modifier
                    .padding(start = 12.dp)
                    .lightClickable(onClick = onEdit ?: onClick),
            )
        }
    }
}

@Preview(widthDp = 1080 / 3, heightDp = 400 / 3, showBackground = true)
@Composable
private fun PreviewLightEditableRowDark() {
    LightTheme(colors = LightThemeColors.Dark) {
        Column {
            LightEditableRow(label = "Biceps", onClick = {})
            LightEditableRow(
                label = "Bench Press",
                subscript = "Chest + Triceps",
                onClick = {},
            )
            LightEditableRow(
                superscript = "Primary muscle group",
                label = "Chest",
                onClick = {},
            )
            LightEditableRow(label = "Read only", editable = false, onClick = {})
        }
    }
}
