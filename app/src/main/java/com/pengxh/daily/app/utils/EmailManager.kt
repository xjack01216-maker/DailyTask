package com.pengxh.daily.app.utils

// import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import java.util.Properties
import javax.activation.DataHandler
import javax.activation.FileDataSource
// import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
// import javax.mail.search.FlagTerm
// import javax.mail.Flags

object EmailManager {
    private val kTag = "EmailManager"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class EmailConfig(val outbox: String, val authCode: String, val inbox: String)

    private fun loadEmailConfig(onFailure: ((String) -> Unit)?): EmailConfig? {
        val obj = ConfigStore.get().load(Constant.EMAIL_CONFIG_KEY)
        if (obj.isEmpty) {
            onFailure?.invoke("邮箱未配置，无法发送邮件")
            return null
        }
        return EmailConfig(
            outbox = obj.get("outbox").asString,
            authCode = obj.get("authCode").asString,
            inbox = obj.get("inbox").asString
        )
    }

    private fun getSmtpHost(email: String): String {
        val domain = email.substringAfter("@", "").lowercase()
        return when {
            domain.contains("qq.com") -> "smtp.qq.com"
            domain.contains("163.com") -> "smtp.163.com"
            domain.contains("126.com") -> "smtp.126.com"
            domain.contains("gmail.com") -> "smtp.gmail.com"
            domain.contains("outlook.com") || domain.contains("hotmail.com") -> "smtp.office365.com"
            else -> "smtp.$domain"
        }
    }

    private fun getImapHost(email: String): String {
        val domain = email.substringAfter("@", "").lowercase()
        return when {
            domain.contains("qq.com") -> "imap.qq.com"
            domain.contains("163.com") -> "imap.163.com"
            domain.contains("126.com") -> "imap.126.com"
            domain.contains("gmail.com") -> "imap.gmail.com"
            domain.contains("outlook.com") || domain.contains("hotmail.com") -> "outlook.office365.com"
            else -> "imap.$domain"
        }
    }

    private fun createSmtpProperties(email: String): Properties {
        val host = getSmtpHost(email)
        return Properties().apply {
            put("mail.smtp.host", host)
            if (host.contains("office365.com")) {
                put("mail.smtp.port", "587")
                put("mail.smtp.auth", "true")
                put("mail.smtp.starttls.enable", "true")
            } else {
                put("mail.smtp.port", "465")
                put("mail.smtp.auth", "true")
                put("mail.smtp.ssl.checkserveridentity", "true")
                put("mail.smtp.ssl.enable", "true")
                put("mail.smtp.socketFactory.class", "javax.net.ssl.SSLSocketFactory")
                put("mail.smtp.socketFactory.port", "465")
            }
        }
    }

    /**
     * 发送普通邮件
     */
    fun sendEmail(
        title: String,
        content: String,
        onSuccess: (() -> Unit)? = null,
        onFailure: ((String) -> Unit)? = null
    ) {
        val config = loadEmailConfig(onFailure) ?: return

        val authenticator = EmailAuthenticator(config.outbox, config.authCode)
        val props = createSmtpProperties(config.outbox)
        val session = Session.getInstance(props, authenticator)

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(config.outbox))
            setRecipient(Message.RecipientType.TO, InternetAddress(config.inbox))
            subject = title
            sentDate = Date()
            setText(content)
        }

        sendAsync(message, onSuccess, onFailure)
    }

    /**
     * 发送带附件的邮件
     */
    fun sendAttachmentEmail(
        title: String,
        content: String,
        filePath: String,
        onSuccess: (() -> Unit)? = null,
        onFailure: ((String) -> Unit)? = null
    ) {
        val config = loadEmailConfig(onFailure) ?: return

        val authenticator = EmailAuthenticator(config.outbox, config.authCode)
        val props = createSmtpProperties(config.outbox)
        val session = Session.getInstance(props, authenticator)

        // 正文部分
        val textPart = MimeBodyPart().apply {
            setText(content)
        }

        // 附件部分
        val attachmentPart = MimeBodyPart().apply {
            val file = File(filePath)
            dataHandler = DataHandler(FileDataSource(file))
            fileName = file.name
        }

        // 组合 multipart
        val multipart = MimeMultipart().apply {
            addBodyPart(textPart)
            addBodyPart(attachmentPart)
        }

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(config.outbox))
            setRecipient(Message.RecipientType.TO, InternetAddress(config.inbox))
            subject = title
            sentDate = Date()
            setContent(multipart)
        }

        sendAsync(message, onSuccess, onFailure)
    }

    /**
     * 异步发送邮件
     */
    private fun sendAsync(
        message: MimeMessage,
        onSuccess: (() -> Unit)? = null,
        onFailure: ((String) -> Unit)? = null
    ) {
        scope.launch {
            try {
                Transport.send(message)
                withContext(Dispatchers.Main) {
                    onSuccess?.invoke()
                }
            } catch (e: Exception) {
                val errorMessage = when {
                    e.message?.contains("535", ignoreCase = true) == true ->
                        "邮箱认证失败，请检查邮箱账号和授权码是否正确"

                    e.message?.contains("authentication failed", ignoreCase = true) == true ->
                        "邮箱认证失败，请确认使用的是授权码而非登录密码"

                    else -> "邮件发送失败: ${e.javaClass.simpleName} - ${e.message}"
                }

                withContext(Dispatchers.Main) {
                    onFailure?.invoke(errorMessage)
                }
            }
        }
    }

    // ===== 邮件轮询已停用：远程指令统一由 NotificationMonitorService 监听邮件通知触发 =====
    // ===== 需要恢复时，去掉以下代码行的注释即可 =====
//    /**
//     * 轮询收取收件箱中的未读邮件指令（支持通过任意带有授权码的邮箱接收 DT# 指令）
//     */
//    fun pollIncomingCommands(onCommandReceived: (command: String) -> Unit) {
//        val config = loadEmailConfig(null) ?: return
//        scope.launch(Dispatchers.IO) {
//            try {
//                val imapHost = getImapHost(config.outbox)
//                val props = Properties().apply {
//                    put("mail.store.protocol", "imaps")
//                    put("mail.imaps.host", imapHost)
//                    put("mail.imaps.port", "993")
//                    put("mail.imaps.ssl.enable", "true")
//                    put("mail.imaps.auth", "true")
//                }
//                val session = Session.getInstance(props)
//                val store = session.getStore("imaps")
//                store.connect(imapHost, config.outbox, config.authCode)
//
//                val folder = store.getFolder("INBOX")
//                folder.open(Folder.READ_WRITE)
//
//                // 搜索未读邮件
//                val unreadMessages = folder.search(FlagTerm(Flags(Flags.Flag.SEEN), false))
//                for (message in unreadMessages) {
//                    val subject = message.subject ?: ""
//                    val content = extractTextContent(message)
//                    val fullText = "$subject\n$content"
//
//                    if (fullText.contains(Constant.COMMAND_PREFIX)) {
//                        val prefixIndex = fullText.lastIndexOf(Constant.COMMAND_PREFIX)
//                        val rawCommand = fullText.substring(prefixIndex + Constant.COMMAND_PREFIX.length).trim()
//                        val command = rawCommand.split("[\n ]".toRegex()).firstOrNull() ?: rawCommand
//                        Log.d(kTag, "通过邮件轮询收到指令: $command")
//                        withContext(Dispatchers.Main) {
//                            onCommandReceived(command)
//                        }
//
//                        // 标记为已读
//                        message.setFlag(Flags.Flag.SEEN, true)
//                    }
//                }
//
//                folder.close(false)
//                store.close()
//            } catch (e: Exception) {
//                Log.e(kTag, "轮询邮件指令失败: ${e.message}")
//            }
//        }
//    }
//
//    private fun extractTextContent(p: javax.mail.Part): String {
//        if (p.isMimeType("text/plain")) {
//            return p.content?.toString() ?: ""
//        }
//        if (p.isMimeType("multipart/*")) {
//            val multipart = p.content as? javax.mail.Multipart ?: return ""
//            for (i in 0 until multipart.count) {
//                val bodyPart = multipart.getBodyPart(i)
//                val result = extractTextContent(bodyPart)
//                if (result.isNotBlank()) return result
//            }
//        } else if (p.isMimeType("text/html")) {
//            val html = p.content?.toString() ?: ""
//            return android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
//        }
//        return ""
//    }

}
