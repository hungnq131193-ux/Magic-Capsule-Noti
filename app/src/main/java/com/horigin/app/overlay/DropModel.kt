package com.horigin.app.overlay

import android.app.Notification
import android.app.PendingIntent
import android.graphics.Bitmap

/** What one drop card shows. */
class DropModel(
    /** Which notification this is: another one drips in anew, the same one only changes its words. */
    val key: String,
    val app: String,
    val title: String,
    val text: String,
    val picture: Bitmap,
    /** App logo on the corner of [picture]; null when the picture is the logo itself. */
    val badge: Bitmap?,
    val reply: Notification.Action?,
    val markRead: Notification.Action?,
    val holdMs: Long,
    /** The phone's own banner covers the usual place for a few seconds: stand below it until then. */
    val underBanner: Boolean,
    val onOpen: () -> Unit,
    val onReplied: (String) -> Unit,
    /** The card has started to leave, whatever the reason. */
    val onGone: () -> Unit,
    val onUserDismiss: () -> Unit = {},
    val isCall: Boolean = false,
    val answer: PendingIntent? = null,
    val decline: PendingIntent? = null,
)
