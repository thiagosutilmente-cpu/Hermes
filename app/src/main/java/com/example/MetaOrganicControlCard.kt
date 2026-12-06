package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.network.ApiClient
import com.example.network.MetaOrganicGenerateRequest
import com.example.network.MetaOrganicPostModel
import com.example.network.MetaOrganicSimulateRequest
import com.example.network.MetaOrganicStatusResponse
import kotlinx.coroutines.launch

/**
 * MetaOrganicControlCard
 *
 * Painel de comando do motor de Marketing Orgânico Meta na VPS:
 * - Status Facebook Page + Instagram Business + Webhook Comment-to-DM
 * - Geração automática de Post + Roteiro Reels + Prompt Muse (via Gemini ou Muse na VPS)
 * - Publicação em 1 toque e simulador do gatilho Comment-to-DM
 */
@Composable
fun MetaOrganicControlCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var status by remember { mutableStateOf<MetaOrganicStatusResponse?>(null) }
    var latestPost by remember { mutableStateOf<MetaOrganicPostModel?>(null) }
    var selectedChannel by remember { mutableStateOf("BOTH") }
    var mediaUrlInput by remember { mutableStateOf("") }
    var testKeywordInput by remember { mutableStateOf("MOTO") }
    var simulationPreview by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    fun copyText(label: String, value: String) {
        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clip.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copiado!", Toast.LENGTH_SHORT).show()
    }

    val refreshAll: () -> Unit = {
        isLoading = true
        coroutineScope.launch {
            try {
                val api = ApiClient.getApiService()
                val stResp = api.getMetaOrganicStatus()
                if (stResp.isSuccessful && stResp.body() != null) {
                    status = stResp.body()
                }
                val postsResp = api.getMetaOrganicPosts()
                if (postsResp.isSuccessful) {
                    latestPost = postsResp.body()?.posts?.firstOrNull()
                }
            } catch (_: Exception) {
                // Mantém estado atual sem quebrar a UI offline
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshAll()
    }

    val fbOk = status?.facebookConnected == true
    val igOk = status?.instagramConnected == true
    val whOk = status?.webhookConfigured == true

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_meta_organic_automation"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1614)),
        border = BorderStroke(
            width = 1.2.dp,
            brush = Brush.horizontalGradient(
                listOf(Color(0xFF00FF88), Color(0xFF00F2FE))
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Cabeçalho
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF00FF88).copy(alpha = 0.16f))
                            .border(1.dp, Color(0xFF00FF88).copy(alpha = 0.5f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = "Meta Orgânico",
                            tint = Color(0xFF00FF88),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "AUTOMAÇÃO META ORGÂNICO",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp
                        )
                        Text(
                            text = "FB Page + IG Business + Comment-to-DM (${status?.aiProvider?.uppercase() ?: "VPS"})",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = refreshAll,
                    modifier = Modifier.testTag("btn_refresh_meta_organic")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = Color(0xFF00FF88),
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Atualizar Meta Orgânico",
                            tint = Color(0xFF00F2FE)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Badges de conexão
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OrganicStatusPill("FB Page", fbOk, Modifier.weight(1f))
                OrganicStatusPill("IG Business", igOk, Modifier.weight(1f))
                OrganicStatusPill("Webhook DM", whOk, Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Publicados: ${status?.publishedPosts ?: 0} • Na Fila: ${status?.queuedPosts ?: 0} • DMs/Comentários: ${status?.totalInteractions ?: 0}",
                color = Color(0xFFCBD5E1),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Seletor de Canal
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("BOTH" to "FB + IG", "INSTAGRAM" to "Só IG", "FACEBOOK" to "Só FB").forEach { (ch, label) ->
                    val selected = selectedChannel == ch
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Color(0xFF00FF88).copy(alpha = 0.18f) else Color(0xFF151E1C))
                            .border(
                                1.dp,
                                if (selected) Color(0xFF00FF88) else Color(0xFF263330),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { selectedChannel = ch }
                            .testTag("btn_channel_${ch.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color(0xFF00FF88) else Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Black else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = mediaUrlInput,
                onValueChange = { mediaUrlInput = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_meta_organic_media_url"),
                label = { Text("URL pública da Imagem/Reels (.jpg ou .mp4) — opcional", fontSize = 10.sp) },
                placeholder = { Text("http://187.77.248.73/assets/...", color = Color.Gray, fontSize = 11.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF00FF88),
                    unfocusedBorderColor = Color(0xFF263330),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color(0xFF080D0C),
                    unfocusedContainerColor = Color(0xFF080D0C)
                ),
                shape = RoundedCornerShape(10.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Ações principais: Gerar Post + Descobrir IG
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        isLoading = true
                        coroutineScope.launch {
                            try {
                                val api = ApiClient.getApiService()
                                val res = api.generateMetaOrganicPost(
                                    MetaOrganicGenerateRequest(
                                        pillar = "MESCLAGEM_E_LUCRO",
                                        channel = selectedChannel,
                                        mediaUrl = mediaUrlInput.trim(),
                                        generateMedia = false,
                                        mediaType = if (mediaUrlInput.trim().lowercase().endsWith(".mp4")) "video" else "image",
                                        autoPublish = false
                                    )
                                )
                                if (res.isSuccessful && res.body()?.post != null) {
                                    latestPost = res.body()!!.post
                                    Toast.makeText(context, "Post + roteiro gerados via ${res.body()!!.aiProvider}!", Toast.LENGTH_SHORT).show()
                                    refreshAll()
                                } else if (res.code() == 401 || res.code() == 403) {
                                    Toast.makeText(context, "Autentique como Admin na VPS para gerar posts.", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, "Falha ao gerar post orgânico (HTTP ${res.code()}).", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(context, "Erro de rede: ${e.message}", Toast.LENGTH_SHORT).show()
                            } finally {
                                isLoading = false
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_generate_meta_organic_post"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF88), contentColor = Color.Black)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Gerar Post IA", fontWeight = FontWeight.Black, fontSize = 11.5.sp)
                }

                OutlinedButton(
                    onClick = {
                        isLoading = true
                        coroutineScope.launch {
                            try {
                                val api = ApiClient.getApiService()
                                val res = api.discoverMetaIgAccount()
                                if (res.isSuccessful && res.body()?.success == true) {
                                    Toast.makeText(context, res.body()?.message ?: "IG Business conectado!", Toast.LENGTH_LONG).show()
                                    refreshAll()
                                } else {
                                    val err = res.body()?.error ?: "Configure META_ACCESS_TOKEN e META_PAGE_ID na VPS."
                                    Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(context, "Erro ao consultar Página Meta: ${e.message}", Toast.LENGTH_SHORT).show()
                            } finally {
                                isLoading = false
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_discover_meta_ig"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00F2FE)),
                    border = BorderStroke(1.dp, Color(0xFF00F2FE).copy(alpha = 0.5f))
                ) {
                    Text("Descobrir IG", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }

            // Prévia do último post gerado
            latestPost?.let { post ->
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF080D0C))
                        .border(1.dp, Color(0xFF1F2D29), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "#${post.id} • ${post.status} • CTA '${post.ctaKeyword}'",
                                color = Color(0xFFFFB800),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = post.channel,
                                color = Color(0xFF00F2FE),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(post.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(post.caption, color = Color(0xFFCBD5E1), fontSize = 11.sp, lineHeight = 15.sp)

                        if (post.museVideoPrompt.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Prompt Muse Reels: ${post.museVideoPrompt}",
                                color = Color(0xFF00F2FE),
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                        }
                        if (post.errorMessage.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(post.errorMessage, color = Color(0xFFF87171), fontSize = 10.sp)
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    isLoading = true
                                    coroutineScope.launch {
                                        try {
                                            val res = ApiClient.getApiService().publishMetaOrganicPost(post.id)
                                            if (res.isSuccessful && res.body()?.success == true) {
                                                Toast.makeText(context, "Publicado no Meta (${res.body()?.status})!", Toast.LENGTH_LONG).show()
                                            } else {
                                                val err = res.body()?.error ?: "HTTP ${res.code()}"
                                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                            }
                                            refreshAll()
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Erro ao publicar: ${e.message}", Toast.LENGTH_SHORT).show()
                                        } finally {
                                            isLoading = false
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_publish_meta_organic_post"),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00F2FE), contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Publicar Agora", fontWeight = FontWeight.Black, fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    val bundle = "${post.caption}\n\n---\nPROMPT MUSE:\n${post.museVideoPrompt}"
                                    copyText("Legenda + Prompt Muse", bundle)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_copy_meta_organic_post"),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copiar Tudo", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Teste rápido Comment-to-DM
            Text(
                text = "TESTE COMMENT-TO-DM (INSTAGRAM / FACEBOOK):",
                color = Color(0xFF94A3B8),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = testKeywordInput,
                    onValueChange = { testKeywordInput = it },
                    modifier = Modifier
                        .weight(1.2f)
                        .testTag("input_meta_organic_test_keyword"),
                    singleLine = true,
                    placeholder = { Text("Ex: MOTO", color = Color.Gray, fontSize = 11.sp) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF00F2FE),
                        unfocusedBorderColor = Color(0xFF263330),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF080D0C),
                        unfocusedContainerColor = Color(0xFF080D0C)
                    ),
                    shape = RoundedCornerShape(10.dp)
                )
                Button(
                    onClick = {
                        coroutineScope.launch {
                            try {
                                val res = ApiClient.getApiService().simulateMetaOrganicComment(
                                    MetaOrganicSimulateRequest(
                                        commentText = testKeywordInput.trim().ifBlank { "MOTO" },
                                        channel = "INSTAGRAM"
                                    )
                                )
                                if (res.isSuccessful && res.body() != null) {
                                    val body = res.body()!!
                                    simulationPreview = "Comentário: ${body.publicReply}\nDirect DM: ${body.dmMessage}"
                                    refreshAll()
                                } else {
                                    Toast.makeText(context, "Falha ao simular Comment-to-DM (HTTP ${res.code()}).", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(context, "Erro: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_test_meta_organic_comment"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB800), contentColor = Color.Black)
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Testar DM", fontWeight = FontWeight.Black, fontSize = 11.sp)
                }
            }

            if (simulationPreview.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF080D0C))
                        .padding(10.dp)
                ) {
                    Text(simulationPreview, color = Color(0xFF00FF88), fontSize = 10.5.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun OrganicStatusPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) Color(0xFF00FF88).copy(alpha = 0.14f) else Color(0xFF1F2937))
            .border(
                0.8.dp,
                if (active) Color(0xFF00FF88) else Color(0xFF475569),
                RoundedCornerShape(6.dp)
            )
            .padding(horizontal = 6.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (active) "$label OK" else "$label OFF",
            color = if (active) Color(0xFF00FF88) else Color(0xFF94A3B8),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
