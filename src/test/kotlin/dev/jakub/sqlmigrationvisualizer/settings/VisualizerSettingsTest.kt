package dev.jakub.sqlmigrationvisualizer.settings

import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.JDOMUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jdom.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisualizerSettingsTest {

    @Test
    fun `ER table position has bean-friendly defaults for persisted state`() {
        val position = VisualizerSettings.ErTablePosition()

        assertEquals(0.0, position.x)
        assertEquals(0.0, position.y)

        position.x = 8.0
        position.y = 13.0

        assertEquals(8.0, position.x)
        assertEquals(13.0, position.y)
    }

    @Test
    fun `loaded state is sanitized to supported settings values`() {
        val settings = VisualizerSettings()

        settings.loadState(
            VisualizerSettings.State(
                defaultTab = "missing",
                preferredSqlDialect = "oracle",
                erLayoutColumns = 999,
                erTablePositions = mapOf(
                    "1" to mapOf(
                        " users " to VisualizerSettings.ErTablePosition(Double.NaN, Double.POSITIVE_INFINITY)
                    )
                ),
                lastDiffFromVersion = "-4",
                lastDiffToVersion = " 1_1 ",
                searchResultLimit = 2,
                defaultMigrationDirectory = " migrations ",
                additionalMigrationDirectories = " db/migrations ",
                migrationFileNamePattern = "   "
            )
        )

        val state = settings.state
        val position = state.erTablePositions["1"]?.get("users")

        assertEquals("timeline", state.defaultTab)
        assertEquals("generic", state.preferredSqlDialect)
        assertEquals(10, state.erLayoutColumns)
        assertNotNull(position)
        assertEquals(0.0, position.x)
        assertEquals(0.0, position.y)
        assertEquals("", state.lastDiffFromVersion)
        assertEquals("1.1", state.lastDiffToVersion)
        assertEquals(5, state.searchResultLimit)
        assertEquals("migrations", state.defaultMigrationDirectory)
        assertEquals("db/migrations", state.additionalMigrationDirectories)
        assertEquals("{version}", state.migrationFileNamePattern)
    }

    @Test
    fun `saving ER layout trims keys and drops non-finite coordinates`() {
        val settings = VisualizerSettings()

        settings.saveErLayout(
            " 2 ",
            mapOf(
                " orders " to VisualizerSettings.ErTablePosition(42.0, Double.NEGATIVE_INFINITY),
                " " to VisualizerSettings.ErTablePosition(1.0, 1.0)
            )
        )

        val versionLayout = settings.state.erTablePositions["2"]
        val position = versionLayout?.get("orders")

        assertEquals(setOf("orders"), versionLayout?.keys)
        assertNotNull(position)
        assertEquals(42.0, position.x)
        assertEquals(0.0, position.y)
    }

    @Test
    fun `the shared settings file no longer gets the ER layout or the diff selection`() {
        val state = VisualizerSettings.State(
            erTablePositions = mapOf("3" to mapOf("users" to VisualizerSettings.ErTablePosition(1.0, 2.0))),
            lastDiffFromVersion = "1",
            lastDiffToVersion = "2",
            preferredSqlDialect = "postgresql"
        )

        val xml = JDOMUtil.write(assertNotNull(saveAsTheIdeDoes(state, SETTINGS)))

        assertFalse(xml.contains("erTablePositions"), xml)
        assertFalse(xml.contains("lastDiff"), xml)
        assertTrue(xml.contains("postgresql"), xml)
        assertEquals("postgresql", loadAsTheIdeDoes(JDOMUtil.load(xml), VisualizerSettings.State::class.java, SETTINGS).preferredSqlDialect)
    }

    @Test
    fun `values written by 1_6_0 and earlier are still read from the shared file`() {
        // 1.5.13 wrote them, and 1.6.0 still did: the IDE stores this state as JSON.
        val legacy = JDOMUtil.load(
            """<component name="$SETTINGS"><![CDATA[{"erTablePositions":{"2":{"orders":{"x":7.0,"y":9.0}}},""" +
                """"lastDiffFromVersion":"1","lastDiffToVersion":"3","preferredSqlDialect":"mysql"}]]></component>"""
        )
        val settings = VisualizerSettings()

        settings.loadState(loadAsTheIdeDoes(legacy, VisualizerSettings.State::class.java, SETTINGS))

        val position = settings.state.erTablePositions["2"]?.get("orders")
        assertNotNull(position)
        assertEquals(7.0, position.x)
        assertEquals(9.0, position.y)
        assertEquals("1", settings.state.lastDiffFromVersion)
        assertEquals("3", settings.state.lastDiffToVersion)
        assertEquals("mysql", settings.state.preferredSqlDialect)
        // Moved out: the next save writes none of it back to the shared file.
        val xml = JDOMUtil.write(assertNotNull(saveAsTheIdeDoes(settings.state, SETTINGS)))
        assertFalse(xml.contains("erTablePositions"), xml)
        assertFalse(xml.contains("lastDiff"), xml)
    }

    @Test
    fun `the workspace keeps ER table positions across a restart`() {
        val workspace = VisualizerWorkspaceState()
        workspace.update {
            copy(
                erTablePositions = mapOf("3" to mapOf("users" to VisualizerSettings.ErTablePosition(12.5, -4.0))),
                lastDiffFromVersion = "2",
                lastDiffToVersion = "3"
            )
        }

        val saved = assertNotNull(saveAsTheIdeDoes(assertNotNull(workspace.state), WORKSPACE))
        val restarted = VisualizerWorkspaceState()
        restarted.loadState(loadAsTheIdeDoes(saved, Element::class.java, WORKSPACE))

        val position = restarted.current.erTablePositions["3"]?.get("users")
        assertNotNull(position)
        assertEquals(12.5, position.x)
        assertEquals(-4.0, position.y)
        assertEquals("2", restarted.current.lastDiffFromVersion)
        assertEquals("3", restarted.current.lastDiffToVersion)
    }

    @Test
    fun `an empty workspace writes nothing`() {
        assertNull(VisualizerWorkspaceState().state)
    }

    @Test
    fun `the workspace reads what 1_6_0 wrote to it`() {
        val written = JDOMUtil.load(
            """
            <component name="$WORKSPACE">
              <option name="erTablePositions">
                <map>
                  <entry key="3">
                    <value>
                      <map>
                        <entry key="users">
                          <value><![CDATA[{
              "x": 10.0,
              "y": 20.0
            }]]></value>
                        </entry>
                      </map>
                    </value>
                  </entry>
                </map>
              </option>
              <option name="lastDiffFromVersion" value="2" />
              <option name="lastDiffToVersion" value="3" />
            </component>
            """.trimIndent()
        )
        val workspace = VisualizerWorkspaceState()

        workspace.loadState(loadAsTheIdeDoes(written, Element::class.java, WORKSPACE))

        val position = workspace.current.erTablePositions["3"]?.get("users")
        assertNotNull(position)
        assertEquals(10.0, position.x)
        assertEquals(20.0, position.y)
        assertEquals("2", workspace.current.lastDiffFromVersion)
        assertEquals("3", workspace.current.lastDiffToVersion)
    }

    @Test
    fun `positions read back as null are dropped instead of failing every later read`() {
        @Suppress("UNCHECKED_CAST")
        val withNull = mapOf("users" to null, "orders" to VisualizerSettings.ErTablePosition(1.0, 2.0))
            as Map<String, VisualizerSettings.ErTablePosition>
        val settings = VisualizerSettings()

        settings.loadState(VisualizerSettings.State(erTablePositions = mapOf("3" to withNull)))

        assertEquals(setOf("orders"), settings.state.erTablePositions["3"]?.keys)
    }

    @Test
    fun `the web UI still gets the ER layout and the diff selection`() {
        val state = VisualizerSettings.State(
            erTablePositions = mapOf("3" to mapOf("users" to VisualizerSettings.ErTablePosition(1.0, 2.0))),
            lastDiffFromVersion = "1",
            lastDiffToVersion = "2"
        )

        val sent = Json.parseToJsonElement(VisualizerSettings.webUiJson(state)).jsonObject

        val users = sent["erTablePositions"]?.jsonObject?.get("3")?.jsonObject?.get("users")?.jsonObject
        assertNotNull(users)
        assertEquals("1.0", users["x"]?.jsonPrimitive?.content)
        assertEquals("1", sent["lastDiffFromVersion"]?.jsonPrimitive?.content)
        assertEquals("2", sent["lastDiffToVersion"]?.jsonPrimitive?.content)
        assertEquals("timeline", sent["defaultTab"]?.jsonPrimitive?.content)
    }

    // The serializer the IDE itself uses to save and load a component's state. Plain
    // XmlSerializer differs from it for kotlinx-@Serializable classes, which hid 1.6.0's bugs.
    // Kotlin-internal on the platform, so reached through its JVM class.
    private fun saveAsTheIdeDoes(state: Any, component: String): Element? =
        storeFunction("serializeState").invoke(null, state, component, PLUGIN, null, RoamingType.DEFAULT) as Element?

    private fun <T : Any> loadAsTheIdeDoes(element: Element, type: Class<T>, component: String): T {
        element.name = "component"
        element.setAttribute("name", component)
        val loaded = storeFunction("deserializeStateWithController")
            .invoke(null, element, type, null, null, component, PLUGIN, RoamingType.DEFAULT)
        return type.cast(assertNotNull(loaded))
    }

    private fun storeFunction(name: String) =
        Class.forName("com.intellij.configurationStore.StateStorageBaseKt").methods.single { it.name == name }

    private companion object {
        const val SETTINGS = "SqlMigrationVisualizerSettings"
        const val WORKSPACE = "SqlMigrationVisualizerWorkspace"
        val PLUGIN: PluginId = PluginId.getId("dev.jakub.sqlmigrationvisualizer")
    }
}
