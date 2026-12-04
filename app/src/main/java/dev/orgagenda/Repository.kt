package dev.orgagenda

import android.content.Context
import android.util.AtomicFile
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import dev.orgagenda.core.Document
import dev.orgagenda.core.parseOrg
import java.io.ByteArrayOutputStream
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.SshTransport
import org.eclipse.jgit.transport.ssh.jsch.JschConfigSessionFactory
import org.eclipse.jgit.transport.ssh.jsch.OpenSshConfig
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.util.FS

private const val knownHost =
    "github.com ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBEmKSENjQEezOmxkZMy7opKgwFB9nkt5YRrYMjNuG5N87uRgg6CLrbo5wAdT/y6v0mKV0U2w0WZ2YB/++Tpockg="

internal fun repositoryName(url: String): String {
    val pattern =
        Regex("""(?:git@github\.com:|ssh://git@github\.com/)([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)""")
    val match =
        pattern.matchEntire(url.trim())
            ?: error("请输入 GitHub SSH 地址，如 git@github.com:owner/repo.git")
    val name = match.groupValues[2].removeSuffix(".git")
    require(name.isNotBlank() && name !in setOf(".", "..")) { "仓库名称无效" }
    return match.groupValues[1].lowercase() + "/" + name.lowercase()
}

enum class ItemKind {
    DIRECTORY,
    FILE,
    SYMLINK,
    SUBMODULE,
}

data class RepoItem(val path: String, val id: String, val kind: ItemKind) {
    val name
        get() = path.substringAfterLast('/')
}

data class Snapshot(
    val url: String,
    val revision: String,
    val documents: List<Document>,
    val gitDir: java.io.File,
    val files: Map<String, RepoItem>,
) {
    val children by lazy { files.values.groupBy { it.path.substringBeforeLast('/', "") } }
}

class Repository(context: Context) {
    private val root = context.noBackupFilesDir.resolve("repositories")
    private val prefs = context.getSharedPreferences("agenda", Context.MODE_PRIVATE)
    private var cache = emptyMap<Pair<String, String>, Document>()

    private fun directory(name: String) = root.resolve(name).apply { mkdirs() }

    private fun identity(name: String): KeyPair {
        val key = AtomicFile(directory(name).resolve("identity"))
        if (key.baseFile.exists()) return KeyPair.load(JSch(), key.readFully(), null)
        val pair = KeyPair.genKeyPair(JSch(), KeyPair.ECDSA, 256)
        val output = key.startWrite()
        try {
            pair.writePrivateKey(output)
            key.finishWrite(output)
        } catch (e: Exception) {
            key.failWrite(output)
            pair.dispose()
            throw e
        }
        return pair
    }

    @Synchronized
    fun publicKey(url: String): String {
        val pair = identity(repositoryName(url))
        return try {
            val buffer = ByteArrayOutputStream()
            pair.writePublicKey(buffer, "org-agenda-android")
            buffer.toString("UTF-8").trim()
        } finally {
            pair.dispose()
        }
    }

    private fun sessions(name: String) =
        object : JschConfigSessionFactory() {
            override fun createDefaultJSch(fs: FS): JSch =
                JSch().apply {
                    setKnownHosts((knownHost + "\n").byteInputStream())
                    val bytes = AtomicFile(directory(name).resolve("identity")).readFully()
                    try {
                        addIdentity("deploy-key", bytes, null, null)
                    } finally {
                        bytes.fill(0)
                    }
                }

            override fun configure(host: OpenSshConfig.Host, session: Session) {
                session.setConfig("StrictHostKeyChecking", "yes")
                session.setConfig("server_host_key", "ecdsa-sha2-nistp256")
                session.setConfig("PreferredAuthentications", "publickey")
            }
        }

    @Synchronized
    fun restore(): Snapshot? {
        val url = prefs.getString("url", null) ?: return null
        val revision = prefs.getString("revision", null) ?: return null
        return Git.open(directory(repositoryName(url)).resolve("objects.git")).use {
            snapshot(it, url, revision)
        }
    }

    @Synchronized
    fun refresh(url: String): Snapshot {
        val name = repositoryName(url)
        val canonical = "git@github.com:" + name + ".git"
        publicKey(canonical)
        val dir = directory(name).resolve("objects.git")
        val store =
            if (dir.resolve("HEAD").exists()) Git.open(dir)
            else Git.init().setBare(true).setDirectory(dir).call()
        return store.use { git ->
            val ssh = sessions(name)
            git.fetch()
                .setRemote(canonical)
                .setRefSpecs(RefSpec("+HEAD:refs/agenda/fetched"))
                .setTimeout(60)
                .setTransportConfigCallback { transport ->
                    (transport as SshTransport).sshSessionFactory = ssh
                }
                .call()
            val revision = git.repository.resolve("refs/agenda/fetched").name
            val result = snapshot(git, canonical, revision)
            check(
                prefs.edit().putString("url", canonical).putString("revision", revision).commit()
            ) {
                "无法保存同步位置"
            }
            result
        }
    }

    private fun snapshot(git: Git, url: String, revision: String): Snapshot {
        val repo = git.repository
        val next = linkedMapOf<Pair<String, String>, Document>()
        val files = linkedMapOf<String, RepoItem>()
        RevWalk(repo).use { revisions ->
            TreeWalk(repo).use { tree ->
                tree.addTree(revisions.parseCommit(ObjectId.fromString(revision)).tree)
                tree.isRecursive = false
                while (tree.next()) {
                    val path = tree.pathString
                    val id = tree.getObjectId(0)
                    val kind =
                        when (tree.getFileMode(0)) {
                            FileMode.TREE -> ItemKind.DIRECTORY
                            FileMode.SYMLINK -> ItemKind.SYMLINK
                            FileMode.GITLINK -> ItemKind.SUBMODULE
                            else -> ItemKind.FILE
                        }
                    files[path] = RepoItem(path, id.name, kind)
                    if (tree.isSubtree) tree.enterSubtree()
                    if (
                        kind != ItemKind.FILE ||
                            !(path.endsWith(".org") || path.endsWith(".org_archive"))
                    )
                        continue
                    val key = path to id.name
                    next[key] =
                        cache[key]
                            ?: repo.open(id).openStream().bufferedReader(Charsets.UTF_8).use {
                                parseOrg(path, it.readText())
                            }
                }
            }
        }
        cache = next
        return Snapshot(url, revision, next.values.toList(), repo.directory, files)
    }
}
