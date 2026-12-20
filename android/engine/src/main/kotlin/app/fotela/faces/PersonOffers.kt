package app.fotela.faces

import uniffi.fotela_app_core.NamedPerson
import uniffi.fotela_app_core.checkPersonName

/** Whom a typed name means: a person of the library, or a new one of that name. */
sealed interface PersonPick {
    data class Known(val person: NamedPerson) : PersonPick
    data class New(val name: String) : PersonPick
}

/**
 * Whom to offer for what was [typed], of [people] with the most photos first. A person of exactly
 * that name comes first and is then the only one of that name: naming somebody twice makes two
 * people. Then those whose name begins with it, those that hold it, and a new person where one may
 * be made. Before anything is typed, the first few.
 */
fun offered(people: List<NamedPerson>, typed: String, allowNew: Boolean): List<PersonPick> {
    val name = checkPersonName(typed)
    val exact = name?.let { people.find { one -> one.name.equals(it, ignoreCase = true) } }
    val words = typed.trim()
    val (begin, hold) = people.filter { it != exact && it.name.contains(words, ignoreCase = true) }
        .partition { it.name.startsWith(words, ignoreCase = true) }
    return listOfNotNull(exact?.let(PersonPick::Known)) +
        (begin + hold).take(MOST).map(PersonPick::Known) +
        listOfNotNull(name?.takeIf { allowNew && exact == null }?.let(PersonPick::New))
}

private const val MOST = 6
