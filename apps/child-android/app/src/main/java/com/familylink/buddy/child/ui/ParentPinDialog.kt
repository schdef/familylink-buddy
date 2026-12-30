package com.familylink.buddy.child.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.ParentPinManager

enum class ParentPinDialogMode {
    ENTER_PIN,
    SET_PIN
}

internal val PARENT_PIN_KEY_ROWS = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("CANCEL", "0", "BACK")
)

internal enum class PinInputError {
    WRONG_PIN,
    MISMATCH_PIN
}

internal enum class PinInputOutcome {
    NONE,
    DISMISSED,
    UNLOCKED,
    PIN_CONFIRMED
}

internal data class ParentPinInputState(
    val enteredPin: String = "",
    val firstEnteredPin: String? = null,
    val error: PinInputError? = null,
    val outcome: PinInputOutcome = PinInputOutcome.NONE,
    val confirmedPin: String? = null
)

internal fun reduceParentPinKeyPress(
    state: ParentPinInputState,
    key: String,
    mode: ParentPinDialogMode,
    storedPin: String?
): ParentPinInputState {
    val cleared = state.copy(error = null, outcome = PinInputOutcome.NONE, confirmedPin = null)
    return when (key) {
        "CANCEL" -> cleared.copy(outcome = PinInputOutcome.DISMISSED)
        "BACK" -> if (cleared.enteredPin.isNotEmpty()) {
            cleared.copy(enteredPin = cleared.enteredPin.dropLast(1))
        } else {
            cleared
        }
        else -> {
            if (cleared.enteredPin.length >= 4) return cleared
            val newPin = cleared.enteredPin + key
            if (newPin.length < 4) {
                cleared.copy(enteredPin = newPin)
            } else if (mode == ParentPinDialogMode.ENTER_PIN) {
                if (ParentPinManager.verifyPin(newPin, storedPin)) {
                    cleared.copy(enteredPin = newPin, outcome = PinInputOutcome.UNLOCKED)
                } else {
                    cleared.copy(enteredPin = "", error = PinInputError.WRONG_PIN)
                }
            } else {
                if (cleared.firstEnteredPin == null) {
                    cleared.copy(enteredPin = "", firstEnteredPin = newPin)
                } else if (newPin == cleared.firstEnteredPin) {
                    cleared.copy(
                        enteredPin = newPin,
                        outcome = PinInputOutcome.PIN_CONFIRMED,
                        confirmedPin = newPin
                    )
                } else {
                    cleared.copy(
                        enteredPin = "",
                        firstEnteredPin = null,
                        error = PinInputError.MISMATCH_PIN
                    )
                }
            }
        }
    }
}

/**
 * 4-digit Number Pad PIN Dialog for unlocking parent settings and configuring parent anti-tamper PIN.
 */
@Composable
fun ParentPinDialog(
    mode: ParentPinDialogMode = ParentPinDialogMode.ENTER_PIN,
    storedPin: String? = null,
    @StringRes titleEnterRes: Int = R.string.pin_dialog_title_enter,
    @StringRes titleSetRes: Int = R.string.pin_dialog_title_set,
    @StringRes titleConfirmRes: Int = R.string.pin_dialog_title_confirm,
    @StringRes subtitleEnterRes: Int = R.string.pin_dialog_subtitle_enter,
    @StringRes subtitleSetRes: Int = R.string.pin_dialog_subtitle_set,
    @StringRes subtitleConfirmRes: Int = R.string.pin_dialog_subtitle_confirm,
    iconEnter: String = "🔒",
    iconSet: String = "🔑",
    onSuccess: () -> Unit = {},
    onPinSet: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    var inputState by remember(mode) { mutableStateOf(ParentPinInputState()) }
    val enteredPin = inputState.enteredPin
    val firstEnteredPin = inputState.firstEnteredPin
    val errorWrongPin = stringResource(R.string.pin_dialog_error_wrong)
    val errorMismatchPin = stringResource(R.string.pin_dialog_error_mismatch)
    val errorMessage = when (inputState.error) {
        PinInputError.WRONG_PIN -> errorWrongPin
        PinInputError.MISMATCH_PIN -> errorMismatchPin
        null -> null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .wrapContentHeight()
                .padding(vertical = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF161F28),
            tonalElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Header Icon
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF66FCF1).copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (mode == ParentPinDialogMode.ENTER_PIN) iconEnter else iconSet,
                        fontSize = 24.sp
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Title
                val title = when {
                    mode == ParentPinDialogMode.ENTER_PIN -> stringResource(titleEnterRes)
                    firstEnteredPin == null -> stringResource(titleSetRes)
                    else -> stringResource(titleConfirmRes)
                }

                Text(
                    text = title,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF66FCF1),
                    textAlign = TextAlign.Center
                )

                // Subtitle
                val subtitle = when {
                    mode == ParentPinDialogMode.ENTER_PIN -> stringResource(subtitleEnterRes)
                    firstEnteredPin == null -> stringResource(subtitleSetRes)
                    else -> stringResource(subtitleConfirmRes)
                }

                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = Color(0xFFC5C6C7),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
                )

                // PIN dots indicator (4 circles)
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    for (i in 0 until 4) {
                        val isFilled = i < enteredPin.length
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 10.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isFilled) Color(0xFF66FCF1) else Color(0xFF1F2833)
                                )
                                .border(
                                    width = 2.dp,
                                    color = if (isFilled) Color(0xFF66FCF1) else Color(0xFF45A29E).copy(alpha = 0.5f),
                                    shape = CircleShape
                                )
                        )
                    }
                }

                // Error Message if any
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        fontSize = 13.sp,
                        color = Color(0xFFEF4444),
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.height(24.dp))
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Custom 3x4 Number Pad
                val cancelText = stringResource(R.string.btn_cancel)

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    for (row in PARENT_PIN_KEY_ROWS) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            for (key in row) {
                                KeypadButton(
                                    key = key,
                                    cancelLabel = cancelText,
                                    onClick = {
                                        val nextState = reduceParentPinKeyPress(
                                            state = inputState,
                                            key = key,
                                            mode = mode,
                                            storedPin = storedPin
                                        )
                                        inputState = nextState
                                        when (nextState.outcome) {
                                            PinInputOutcome.DISMISSED -> onDismiss()
                                            PinInputOutcome.UNLOCKED -> onSuccess()
                                            PinInputOutcome.PIN_CONFIRMED -> {
                                                nextState.confirmedPin?.let { onPinSet(it) }
                                            }
                                            PinInputOutcome.NONE -> {}
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadButton(
    key: String,
    cancelLabel: String? = null,
    onClick: () -> Unit
) {
    val isAction = key == "CANCEL" || key == "BACK"
    val resolvedCancelLabel = cancelLabel ?: stringResource(R.string.btn_cancel)
    val displayText = when (key) {
        "CANCEL" -> resolvedCancelLabel
        "BACK" -> "⌫"
        else -> key
    }

    Box(
        modifier = Modifier
            .size(width = if (key == "CANCEL") 84.dp else 72.dp, height = 54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isAction) Color(0xFF1F2833).copy(alpha = 0.6f) else Color(0xFF1F2833)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = displayText,
            fontSize = if (key == "CANCEL") 12.sp else if (key == "BACK") 20.sp else 22.sp,
            fontWeight = if (isAction) FontWeight.Normal else FontWeight.Bold,
            color = if (key == "CANCEL") Color(0xFFEF4444) else Color.White
        )
    }
}
