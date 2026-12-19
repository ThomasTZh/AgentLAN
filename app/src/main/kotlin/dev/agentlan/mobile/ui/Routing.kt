package dev.agentlan.mobile.ui

import dev.agentlan.mobile.data.ConnectionsFile

/** Top-level screens of the app. */
enum class AppRoute { Boot, Connect, Chats, Scanner, Settings }

/**
 * Launch rule from the product brief: with no saved connections the app opens
 * the connect screen; otherwise it opens the chat list of the last-used
 * connection ([ConnectionsFile.active] resolves the active entry with a
 * last-used fallback).
 */
fun initialRoute(connections: ConnectionsFile): AppRoute =
    if (connections.connections.isEmpty()) AppRoute.Connect else AppRoute.Chats
