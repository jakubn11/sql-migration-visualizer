package dev.jakub.sqlmigrationvisualizer.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.project.Project
import kotlinx.serialization.json.Json
import org.jdom.Element

/**
 * The part of the visualizer's state that belongs to one person's working copy, kept in
 * the workspace file (`.idea/workspace.xml`, which teams don't commit) rather than in the
 * shared `SqlMigrationVisualizer.xml`: where each table was dragged in the ER diagram and
 * the last two versions compared. Both change all the time and differ per person, so in
 * a shared file they churned for everyone who commits `.idea`.
 *
 * [VisualizerSettings] still hands these out as part of its state; it reads and writes
 * them here.
 */
@Service(Service.Level.PROJECT)
@State(
    name = "SqlMigrationVisualizerWorkspace",
    storages = [Storage(StoragePathMacros.WORKSPACE_FILE)]
)
class VisualizerWorkspaceState : PersistentStateComponent<Element> {

    data class State(
        val erTablePositions: Map<String, Map<String, VisualizerSettings.ErTablePosition>> = emptyMap(),
        val lastDiffFromVersion: String = "",
        val lastDiffToVersion: String = ""
    )

    @Volatile
    private var myState = State()

    val current: State
        get() = myState

    // Written as plain XML rather than through a state bean: the IDE stores a
    // kotlinx-@Serializable value nested in a bean (ErTablePosition) as JSON and reads it
    // back as null, which is how 1.6.0 lost every saved layout.
    override fun getState(): Element? = toElement(myState).takeUnless { it.children.isEmpty() }

    override fun loadState(state: Element) {
        myState = fromElement(state)
    }

    fun update(transform: State.() -> State) {
        myState = myState.transform()
    }

    companion object {
        fun getInstance(project: Project): VisualizerWorkspaceState =
            project.getService(VisualizerWorkspaceState::class.java)

        private val positionJson = Json { ignoreUnknownKeys = true }

        internal fun toElement(state: State): Element {
            val root = Element("state")
            if (state.lastDiffFromVersion.isNotEmpty() || state.lastDiffToVersion.isNotEmpty()) {
                root.addContent(
                    Element("diff")
                        .setAttribute("from", state.lastDiffFromVersion)
                        .setAttribute("to", state.lastDiffToVersion)
                )
            }
            for ((version, positions) in state.erTablePositions) {
                if (positions.isEmpty()) continue
                val layout = Element("layout").setAttribute("version", version)
                for ((table, position) in positions) {
                    layout.addContent(
                        Element("table")
                            .setAttribute("name", table)
                            .setAttribute("x", position.x.toString())
                            .setAttribute("y", position.y.toString())
                    )
                }
                root.addContent(layout)
            }
            return root
        }

        internal fun fromElement(element: Element): State {
            val layouts = LinkedHashMap<String, Map<String, VisualizerSettings.ErTablePosition>>()
            for (layout in element.getChildren("layout")) {
                val version = layout.getAttributeValue("version") ?: continue
                val positions = LinkedHashMap<String, VisualizerSettings.ErTablePosition>()
                for (table in layout.getChildren("table")) {
                    val name = table.getAttributeValue("name") ?: continue
                    val x = table.getAttributeValue("x")?.toDoubleOrNull() ?: continue
                    val y = table.getAttributeValue("y")?.toDoubleOrNull() ?: continue
                    positions[name] = VisualizerSettings.ErTablePosition(x, y)
                }
                layouts[version] = positions
            }
            val diff = element.getChild("diff")
            var from = diff?.getAttributeValue("from").orEmpty()
            var to = diff?.getAttributeValue("to").orEmpty()

            // What 1.6.0 wrote: the bean form, each position a JSON text.
            for (option in element.getChildren("option")) {
                when (option.getAttributeValue("name")) {
                    "lastDiffFromVersion" -> if (from.isEmpty()) from = option.getAttributeValue("value").orEmpty()
                    "lastDiffToVersion" -> if (to.isEmpty()) to = option.getAttributeValue("value").orEmpty()
                    "erTablePositions" -> if (layouts.isEmpty()) layouts.putAll(legacyLayouts(option))
                }
            }
            return State(layouts, from, to)
        }

        private fun legacyLayouts(option: Element): Map<String, Map<String, VisualizerSettings.ErTablePosition>> {
            val layouts = LinkedHashMap<String, Map<String, VisualizerSettings.ErTablePosition>>()
            for (versionEntry in option.getChild("map")?.getChildren("entry").orEmpty()) {
                val version = versionEntry.getAttributeValue("key") ?: continue
                val positions = LinkedHashMap<String, VisualizerSettings.ErTablePosition>()
                for (tableEntry in versionEntry.getChild("value")?.getChild("map")?.getChildren("entry").orEmpty()) {
                    val table = tableEntry.getAttributeValue("key") ?: continue
                    val text = tableEntry.getChild("value")?.textTrim ?: continue
                    val position = runCatching {
                        positionJson.decodeFromString(VisualizerSettings.ErTablePosition.serializer(), text)
                    }.getOrNull() ?: continue
                    positions[table] = position
                }
                layouts[version] = positions
            }
            return layouts
        }
    }
}
