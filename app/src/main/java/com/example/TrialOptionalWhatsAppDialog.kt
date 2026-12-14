package com.example

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Dialog leve e opcional para capturar o WhatsApp antes de liberar o teste grátis de 7 dias.
 * O usuário pode preencher o número (para suporte e aviso de vencimento) ou pular com 1 toque.
 */
@Composable
fun TrialOptionalWhatsAppDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onConfirmStartTrial: (optionalPhone: String) -> Unit
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val savedPhone = remember {
        context.getSharedPreferences("radar_payer_profile_prefs", Context.MODE_PRIVATE)
            .getString("payer_phone", "")
            .orEmpty()
    }
    var phoneInput by remember { mutableStateOf(savedPhone) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isLoading,
            dismissOnClickOutside = !isLoading
        )
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.surface,
            border = BorderStroke(palette.borderWidth, palette.emerald.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dialog_trial_optional_whatsapp")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CardGiftcard,
                            contentDescription = "Teste grátis de 7 dias",
                            tint = palette.emerald,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Ativar 7 Dias Grátis",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = PlusJakartaFontFamily
                        )
                    }
                    IconButton(
                        onClick = { if (!isLoading) onDismiss() },
                        enabled = !isLoading,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("btn_close_trial_whatsapp_dialog")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar",
                            tint = palette.textMuted
                        )
                    }
                }

                Text(
                    text = "Quer receber suporte rápido e um lembrete antes do seu teste terminar no WhatsApp? Este campo é opcional.",
                    color = palette.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = PlusJakartaFontFamily
                )

                OutlinedTextField(
                    value = phoneInput,
                    onValueChange = {
                        phoneInput = it
                        validationError = null
                    },
                    enabled = !isLoading,
                    label = { Text("WhatsApp com DDD (Opcional)", fontSize = 12.sp) },
                    placeholder = {
                        Text(
                            "Ex: (47) 99999-9999",
                            fontSize = 13.sp,
                            color = palette.textMuted
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Phone,
                            contentDescription = "Telefone WhatsApp",
                            tint = palette.emerald,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.emerald,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedLabelColor = palette.emerald,
                        unfocusedLabelColor = palette.textMuted,
                        focusedContainerColor = palette.cardSurface,
                        unfocusedContainerColor = palette.cardSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_trial_optional_whatsapp")
                )

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        color = palette.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                val digits = phoneInput.filter { it.isDigit() }
                Button(
                    onClick = {
                        if (digits.isNotEmpty() && digits.length < 10) {
                            validationError = "Informe DDD + número (mín. 10 dígitos) ou toque em Pular."
                            return@Button
                        }
                        onConfirmStartTrial(phoneInput.trim())
                    },
                    enabled = !isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = palette.onPrimaryAction
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("btn_confirm_trial_with_whatsapp")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = palette.onPrimaryAction,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Validando aparelho...",
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp
                        )
                    } else {
                        Text(
                            text = if (digits.length >= 10) {
                                "Ativar 7 dias com WhatsApp"
                            } else {
                                "Ativar 7 dias grátis"
                            },
                            fontWeight = FontWeight.Black,
                            fontSize = 14.sp
                        )
                    }
                }

                TextButton(
                    onClick = { onConfirmStartTrial("") },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_skip_trial_whatsapp")
                ) {
                    Text(
                        text = "Pular e ativar sem WhatsApp",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
