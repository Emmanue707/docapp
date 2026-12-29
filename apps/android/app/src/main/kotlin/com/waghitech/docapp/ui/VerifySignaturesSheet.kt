package com.waghitech.docapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.waghitech.docapp.R
import uniffi.docsuite_ffi.SignatureReportFfi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifySignaturesSheet(
    visible: Boolean,
    reports: List<SignatureReportFfi>?,
    onDismiss: () -> Unit,
) {
    if (!visible || reports == null) {
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.verify_signatures),
                style = MaterialTheme.typography.titleLarge,
            )
            if (reports.isEmpty()) {
                Text(stringResource(R.string.verify_no_signatures))
            } else {
                reports.forEachIndexed { i, report ->
                    SignatureRow(index = i + 1, report = report)
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.dismiss))
            }
        }
    }
}

@Composable
private fun SignatureRow(
    index: Int,
    report: SignatureReportFfi,
) {
    val valid = report.digestOk && report.signatureValid
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.verify_signature_n, index),
                style = MaterialTheme.typography.titleMedium,
            )
            AssistChip(
                onClick = {},
                label = {
                    Text(
                        if (valid) {
                            stringResource(R.string.verify_valid)
                        } else {
                            stringResource(R.string.verify_invalid)
                        },
                    )
                },
                colors =
                    AssistChipDefaults.assistChipColors(
                        containerColor =
                            if (valid) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                    ),
            )
        }
        if (report.signerCn.isNotBlank()) {
            Text(report.signerCn, style = MaterialTheme.typography.bodyLarge)
        }
        report.signingTime?.let { time ->
            Text(
                stringResource(R.string.verify_signed_at, time),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            signatureDetails(report),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun signatureDetails(report: SignatureReportFfi): String {
    val parts = mutableListOf<String>()
    if (!report.digestOk) {
        parts.add("digest mismatch")
    }
    if (!report.signatureValid) {
        parts.add("signature invalid")
    }
    if (!report.coversDocument) {
        parts.add("partial coverage")
    }
    if (report.certTrust.isNotBlank()) {
        parts.add(report.certTrust)
    }
    return parts.joinToString(" · ").ifBlank { "OK" }
}