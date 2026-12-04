package dev.orgagenda

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.orgagenda.core.compileQuery
import dev.orgagenda.core.views
import java.io.Serializable
import org.json.JSONArray
import org.json.JSONObject

internal const val manageViews = "管理自定义视图…"

internal data class ViewBlock(
    val type: String = "Agenda",
    val query: String = "",
    val filter: String = "",
) : Serializable

internal data class CustomView(
    val name: String = "",
    val blocks: List<ViewBlock> = listOf(ViewBlock()),
) : Serializable

internal fun SharedPreferences.customViews(): List<CustomView> {
    val data = JSONArray(getString("customViews", "[]"))
    return List(data.length()) { i ->
        val v = data.getJSONObject(i)
        val blocks = v.getJSONArray("blocks")
        CustomView(
            v.getString("name"),
            List(blocks.length()) { j ->
                val b = blocks.getJSONObject(j)
                ViewBlock(b.getString("type"), b.optString("query"), b.optString("filter"))
            },
        )
    }
}

internal fun SharedPreferences.storeViews(items: List<CustomView>) {
    val data = JSONArray()
    for (v in items) {
        val blocks = JSONArray()
        for (b in v.blocks) blocks.put(
            JSONObject().put("type", b.type).put("query", b.query).put("filter", b.filter)
        )
        data.put(JSONObject().put("name", v.name).put("blocks", blocks))
    }
    edit().putString("customViews", data.toString()).apply()
}

@Composable
internal fun ViewManager(
    items: List<CustomView>,
    names: Set<String>,
    close: () -> Unit,
    change: (List<CustomView>, String?, String?) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf<CustomView?>(null) }
    var original by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    fun edit(item: CustomView?) {
        original = item?.name
        draft = item ?: CustomView()
        error = ""
    }
    val v = draft
    if (v == null) {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("自定义视图") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    items.forEach {
                        Text(
                            it.name,
                            Modifier.fillMaxWidth().clickable { edit(it) }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { edit(null) }) { Text("新建视图") } },
            dismissButton = { TextButton(onClick = close) { Text("关闭") } },
        )
        return
    }
    fun replace(index: Int, block: ViewBlock) {
        draft = v.copy(blocks = v.blocks.toMutableList().apply { set(index, block) })
        error = ""
    }
    fun move(index: Int, offset: Int) {
        draft =
            v.copy(blocks = v.blocks.toMutableList().apply { add(index + offset, removeAt(index)) })
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("删除“" + original + "”？") },
            confirmButton = {
                TextButton(
                    onClick = { change(items.filterNot { it.name == original }, original, null) }
                ) {
                    Text("删除")
                }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("取消") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { draft = null },
        title = { Text(if (original == null) "新建视图" else "编辑视图") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    v.name,
                    {
                        draft = v.copy(name = it)
                        error = ""
                    },
                    singleLine = true,
                    label = { Text("视图名称") },
                )
                v.blocks.forEachIndexed { i, b ->
                    HorizontalDivider()
                    Pick(b.type, views.filterNot { it == "组合视图" }) { replace(i, b.copy(type = it)) }
                    if (b.type in listOf("关键词搜索", "标签／属性／状态"))
                        OutlinedTextField(
                            b.query,
                            { replace(i, b.copy(query = it)) },
                            singleLine = true,
                            label = { Text(b.type) },
                        )
                    OutlinedTextField(
                        b.filter,
                        { replace(i, b.copy(filter = it)) },
                        singleLine = true,
                        label = { Text("结果过滤（可选）") },
                    )
                    Row {
                        TextButton(onClick = { move(i, -1) }, enabled = i > 0) { Text("上移") }
                        TextButton(onClick = { move(i, 1) }, enabled = i < v.blocks.lastIndex) {
                            Text("下移")
                        }
                        TextButton(
                            onClick = {
                                draft = v.copy(blocks = v.blocks.filterIndexed { j, _ -> i != j })
                            },
                            enabled = v.blocks.size > 1,
                        ) {
                            Text("移除")
                        }
                    }
                }
                TextButton(onClick = { draft = v.copy(blocks = v.blocks + ViewBlock()) }) {
                    Text("添加区块")
                }
                if (original != null) TextButton(onClick = { removing = true }) { Text("删除视图") }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val name = v.name.trim()
                    val problem =
                        runCatching {
                                require(name.isNotEmpty()) { "请输入视图名称" }
                                require(
                                    name !in views &&
                                        name != manageViews &&
                                        (name == original || items.none { it.name == name })
                                ) {
                                    "名称已被使用"
                                }
                                v.blocks.forEach { b ->
                                    if (b.type in listOf("关键词搜索", "标签／属性／状态"))
                                        require(b.query.isNotBlank()) { "请输入查询内容" }
                                    if (b.type == "标签／属性／状态") compileQuery(b.query)
                                    compileQuery(b.filter, true, names)
                                }
                            }
                            .exceptionOrNull()
                    if (problem != null) error = problem.localizedMessage ?: "查询无效"
                    else {
                        val updated = v.copy(name = name)
                        change(
                            if (original == null) items + updated
                            else items.map { if (it.name == original) updated else it },
                            original,
                            name,
                        )
                    }
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = { draft = null }) { Text("取消") } },
    )
}
