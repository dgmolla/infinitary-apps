package com.getinfinitary.kit

/**
 * What the computer's page in Settings says the phone may do on the computer, as the iPhone's words it: read only,
 * naming the side to update, while the computer is in contact and lets this phone only read, and all of it otherwise.
 * It follows the connection, not the reach words, which stay In reach a while after contact is lost; `changesOff` is
 * the state the page redraws on.
 */
fun PhoneSession.capability(changesOff: String?): String =
    changesOff?.takeIf { contact == PhoneReach.InReach && access.value != "full" }?.let { PhoneMessages.`phoneSettingsCapabilityRead`(`update` = it) }
        ?: PhoneMessages.`phoneSettingsCapabilityFull`()
