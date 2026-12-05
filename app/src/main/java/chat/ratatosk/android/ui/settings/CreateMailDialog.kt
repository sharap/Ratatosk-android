package chat.ratatosk.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.ratatosk.android.R
import chat.ratatosk.android.ui.model.MailServerStep

/**
 * Завести новый chatmail-ящик: назвать сервер или выбрать из перечня (0.5).
 *
 * # Отчего перечень вообще приносится
 *
 * Чтобы завести ящик, надо назвать сервер, а человеку, не знающему слова
 * «chatmail», назвать его нечем — до этого окна в поле стоял выдуманный
 * `https://chatmail.example/new`, то есть адрес, по которому ящик
 * не заведётся. **Серверов в сборке нет и не будет** (FFI.md): сервер
 * видит, какие адреса переписываются между собой и когда (§14), и выбрать
 * его за человека нельзя. Поэтому перечень приносится во время работы.
 *
 * # Что здесь сделано нарочно
 *
 * **Ничего не выбрано заранее.** Поле пусто, и ни одна строка перечня
 * не отмечена: «первый из перечня» кнопкой по умолчанию — это наш выбор,
 * а он не наш.
 *
 * **Цена сказана до похода.** Слова ядра
 * ([chat.ratatosk.android.ui.model.TransportsApi.mailServerSourceNotice])
 * показываются по нажатию «показать серверы» и остаются на экране рядом
 * с принесённым: тем же текстом ядро говорит, что серверов не проверяло
 * и что пояснения — чужие слова. Убери его после похода, и перечень
 * выглядел бы нашим советом.
 *
 * **Поле ссылки остаётся всегда** — и при отказе, и при пустом перечне:
 * перечень здесь удобство, а не единственный путь (FFI.md).
 *
 * **Отметка показывает ссылку, а не имя.** Выбранным считается тот сервер,
 * чья ссылка стоит в поле; поправил человек поле руками — отметка гаснет,
 * и ящик заведётся по тому, что он видит.
 *
 * @param sourceNotice цена похода — слова ядра, своих не писать.
 */
@Composable
fun CreateMailDialog(
    servers: MailServerStep,
    sourceNotice: String,
    onFetch: () -> Unit,
    onCreate: (url: String, viaTor: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var viaTor by remember { mutableStateOf(true) }
    // Цена названа — значит можно идти. До этого нажатия похода нет.
    var priceSaid by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_mail)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.server_url)) },
                    placeholder = { Text(stringResource(R.string.mail_server_url_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = viaTor, onCheckedChange = { viaTor = it })
                    Text(stringResource(R.string.via_tor))
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (!priceSaid && servers is MailServerStep.Idle) {
                    OutlinedButton(
                        onClick = { priceSaid = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.mail_servers_open)) }
                } else {
                    Text(
                        text = sourceNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    when (servers) {
                        // Цена сказана, похода ещё не было: нажатие здесь
                        // и есть согласие с ней.
                        MailServerStep.Idle -> Button(
                            onClick = onFetch,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.mail_servers_fetch)) }

                        MailServerStep.Going -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.mail_servers_going),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        is MailServerStep.Brought -> {
                            Text(
                                text = stringResource(R.string.mail_servers_pick),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            // Порядок источника: перечень ведут авторы
                            // chatmail, и всякая наша сортировка стала бы
                            // советом.
                            servers.servers.forEach { server ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { url = server.accountUrl }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = url == server.accountUrl,
                                        onClick = { url = server.accountUrl }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = server.host,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                        // Чужой текст: простым текстом и без
                                        // разметки — он не наш совет (FFI.md).
                                        if (server.note.isNotBlank()) {
                                            Text(
                                                text = server.note,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.outline
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Отказ — словами ядра: причин три, и у каждой своё
                        // продолжение, от «повторить позже» до «почтовой
                        // ступени здесь нет». Поле ссылки выше остаётся.
                        is MailServerStep.Refused -> {
                            Text(
                                text = servers.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            if (servers.reason !=
                                org.ratatosk.core.FfiMailServerListRefusal.NOT_IN_THIS_BUILD
                            ) {
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = onFetch,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(stringResource(R.string.retry)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                // Пустой ссылкой заводить нечего, и выдуманной — тоже:
                // поле начинается пустым нарочно.
                enabled = url.isNotBlank(),
                onClick = { onCreate(url.trim(), viaTor) }
            ) { Text(stringResource(R.string.register)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
