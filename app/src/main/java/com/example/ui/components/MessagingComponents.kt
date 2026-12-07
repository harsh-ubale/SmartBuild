package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.UiState
import com.example.data.model.ChatMessageRecord
import com.example.data.model.ConversationThread
import com.example.data.model.UserRole
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.InfoBlueContainer
import com.example.ui.theme.PendingAmber
import com.example.ui.theme.PendingAmberContainer
import com.example.ui.theme.VerifiedEmerald
import kotlinx.coroutines.flow.Flow

@Composable
fun ConversationListSection(
    conversations: List<ConversationThread>,
    viewerIsCustomer: Boolean,
    isAdminAudit: Boolean = false,
    emptyTitle: String = "No conversations yet",
    emptySubtitle: String = "Start an inquiry with a verified Designer or Construction Company.",
    onSelectConversation: (ConversationThread) -> Unit
) {
    if (conversations.isEmpty()) {
        EmptyStateCard(
            icon = Icons.Default.ChatBubbleOutline,
            title = emptyTitle,
            subtitle = emptySubtitle
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            conversations.forEach { thread ->
                val unreadCount = when {
                    isAdminAudit -> 0
                    viewerIsCustomer -> thread.unreadByCustomer
                    else -> thread.unreadByProfessional
                }
                val titleName = when {
                    isAdminAudit -> "${thread.customerName} ↔ ${thread.professionalName}"
                    viewerIsCustomer -> thread.professionalName
                    else -> thread.customerName
                }
                val roleLabel = UserRole.fromRaw(thread.professionalRole).displayName
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectConversation(thread) }
                        .testTag("conversation_card_${thread.id}"),
                    colors = CardDefaults.cardColors(
                        containerColor = if (unreadCount > 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                        else MaterialTheme.colorScheme.surface
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (unreadCount > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(titleName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(roleLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (unreadCount > 0) {
                                Badge { Text("$unreadCount") }
                            } else {
                                Text(
                                    text = formatShortDate(thread.updatedAt ?: thread.createdAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (thread.relatedInquiryId.isNotBlank() || thread.relatedProjectId.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (thread.relatedInquiryId.isNotBlank()) {
                                    StatusPill("Inquiry #${thread.relatedInquiryId.takeLast(6)}", InfoBlueContainer, InfoBlue)
                                }
                                if (thread.relatedProjectId.isNotBlank()) {
                                    StatusPill("Project #${thread.relatedProjectId.take(6).uppercase()}", PendingAmberContainer, PendingAmber)
                                }
                            }
                        }
                        Text(
                            text = thread.lastMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ChatThreadDialog(
    thread: ConversationThread,
    currentUid: String,
    messagesFlow: Flow<UiState<List<ChatMessageRecord>>>,
    isBusy: Boolean,
    readOnly: Boolean = false,
    onMarkRead: () -> Unit = {},
    onSendMessage: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val messagesState by messagesFlow.collectAsStateWithLifecycle(initialValue = UiState.Loading)
    var draft by remember { mutableStateOf("") }

    LaunchedEffect(thread.id) {
        if (!readOnly) onMarkRead()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = if (readOnly) "${thread.customerName} ↔ ${thread.professionalName}"
                    else if (currentUid == thread.customerUid) thread.professionalName else thread.customerName,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = buildString {
                        append(UserRole.fromRaw(thread.professionalRole).displayName)
                        if (thread.relatedInquiryId.isNotBlank()) append(" • Ref ${thread.relatedInquiryId.take(12)}")
                        if (readOnly) append(" • Read-Only Audit")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (val state = messagesState) {
                        is UiState.Loading -> LoadingPane("Loading conversation history...")
                        is UiState.Error -> ErrorPane(state.message)
                        is UiState.Success -> {
                            val msgs = state.data
                            if (msgs.isEmpty()) {
                                EmptyStateCard(
                                    icon = Icons.Default.MarkChatUnread,
                                    title = "Start the conversation",
                                    subtitle = "Messages and inquiries are stored in your project communication history."
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(msgs, key = { it.id }) { msg ->
                                        val isMine = !readOnly && msg.senderUid == currentUid
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
                                        ) {
                                            Surface(
                                                color = if (isMine) MaterialTheme.colorScheme.primaryContainer
                                                else MaterialTheme.colorScheme.surfaceVariant,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.widthIn(max = 280.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = msg.senderName,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (msg.messageType == "INQUIRY") {
                                                            StatusPill("INQUIRY", InfoBlueContainer, InfoBlue)
                                                        }
                                                    }
                                                    Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = formatTimestamp(msg.createdAt),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        if (isMine) {
                                                            val readByPeer = if (currentUid == thread.customerUid) msg.readByProfessional else msg.readByCustomer
                                                            Icon(
                                                                Icons.Default.DoneAll,
                                                                contentDescription = if (readByPeer) "Read" else "Sent",
                                                                tint = if (readByPeer) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!readOnly) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = { Text("Write a message...") },
                            maxLines = 3,
                            modifier = Modifier.weight(1f).testTag("chat_message_input")
                        )
                        FilledIconButton(
                            onClick = {
                                val clean = draft.trim()
                                if (clean.isNotEmpty()) {
                                    onSendMessage(clean)
                                    draft = ""
                                }
                            },
                            enabled = !isBusy && draft.trim().isNotEmpty(),
                            modifier = Modifier.size(48.dp).testTag("send_chat_message_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Message")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
