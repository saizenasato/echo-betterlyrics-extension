package dev.brahmkshatriya.echo.extension.betterlyrics

object TestResources {
    fun read(name: String): String {
        val stream = TestResources::class.java.classLoader?.getResourceAsStream(name)
            ?: error("Missing test resource $name")
        return stream.bufferedReader().use { it.readText() }
    }
}
