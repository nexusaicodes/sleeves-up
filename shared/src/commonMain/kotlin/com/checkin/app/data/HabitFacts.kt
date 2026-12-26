package com.checkin.app.data

/**
 * What the shared habit rules read of a habit: its id (a UUIDv7, permanent, the same on every
 * device), its name (null while it is owed one) and whether it is archived. Each app's habit type
 * implements it, so the rules take habits as the app holds them, with no storage type in `:shared`.
 */
interface HabitFacts {
    val id: String
    val name: String?
    val archived: Boolean
}
