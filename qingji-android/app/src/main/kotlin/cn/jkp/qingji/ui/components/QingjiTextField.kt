package cn.jkp.qingji.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import cn.jkp.qingji.ui.designsystem.locals.QingjiDesign

@Composable
fun QingjiTextField(
    value: String, onValueChange: (String) -> Unit, label: String,
    modifier: Modifier = Modifier, isError: Boolean = false, enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(QingjiDesign.shapes.inputRadius)
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) },
        modifier = modifier.dismissKeyboardOutside(), enabled = enabled, isError = isError, shape = shape,
        colors = fieldColors(),
    )
}

@Composable
fun QingjiPasswordField(
    state: TextFieldState, label: String, modifier: Modifier = Modifier,
    isError: Boolean = false, enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(QingjiDesign.shapes.inputRadius)
    OutlinedSecureTextField(
        state = state, label = { Text(label) }, modifier = modifier.dismissKeyboardOutside(), enabled = enabled,
        isError = isError, shape = shape, colors = fieldColors(),
        textObfuscationMode = TextObfuscationMode.Hidden,
    )
}

@Composable
private fun fieldColors() = with(MaterialTheme.colorScheme) {
    OutlinedTextFieldDefaults.colors(
        focusedContainerColor = surface, unfocusedContainerColor = surface,
        focusedBorderColor = primary, unfocusedBorderColor = outlineVariant,
        focusedLabelColor = onSurfaceVariant,
    )
}
