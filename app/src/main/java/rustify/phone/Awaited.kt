package rustify.phone

/** What is to be done when something that is still on its way is there. */
class Awaited<T> {
    private val all = HashMap<String, MutableList<(T) -> Unit>>()
    fun add(key: String, then: (T) -> Unit) { all.getOrPut(key) { mutableListOf() }.add(then) }
    fun came(key: String, value: T) { all.remove(key)?.forEach { it(value) } }
    /** It will not come: nothing of this may happen later by surprise. */
    fun failed(key: String) { all.remove(key) }
}
