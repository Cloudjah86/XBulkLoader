package com.xbulkloader.ui

import com.xbulkloader.core.MediaSelection
import com.xbulkloader.core.ScanNotice

fun selectionLabel(selection: MediaSelection): String = when (selection) {
    MediaSelection.IMAGES -> "Bilder"
    MediaSelection.VIDEOS -> "Videos"
    MediaSelection.BOTH -> "Beides"
}

fun noticeTitle(notice: ScanNotice): String = when (notice) {
    ScanNotice.LOGIN_REQUIRED -> "Anmeldung erforderlich"
    ScanNotice.CONFIRMATION_REQUIRED -> "X verlangt eine Bestätigung"
    ScanNotice.RATE_LIMITED -> "X begrenzt gerade die Anfragen"
    ScanNotice.ACCOUNT_UNAVAILABLE -> "Konto nicht verfügbar"
    ScanNotice.NETWORK -> "Verbindung fehlgeschlagen"
    ScanNotice.PAGE_UNRECOGNIZED -> "Keine Scandaten von X erhalten"
}

fun noticeMessage(notice: ScanNotice): String = when (notice) {
    ScanNotice.LOGIN_REQUIRED ->
        "Melde dich auf der X-Seite erneut an und tippe danach auf „Weiter scannen“."
    ScanNotice.CONFIRMATION_REQUIRED ->
        "Schließe die Bestätigung auf der X-Seite ab (z. B. Captcha oder Sicherheitsabfrage) und tippe danach auf „Weiter scannen“."
    ScanNotice.RATE_LIMITED ->
        "Warte einen Moment und versuche es dann erneut. XBulkLoader umgeht keine Limits von X."
    ScanNotice.ACCOUNT_UNAVAILABLE ->
        "Das Konto existiert nicht, ist gesperrt oder für dein Konto nicht sichtbar."
    ScanNotice.NETWORK ->
        "Prüfe deine Internetverbindung und versuche es erneut."
    ScanNotice.PAGE_UNRECOGNIZED ->
        "Prüfe auf der X-Seite, ob du angemeldet bist und ob eine Bestätigung nötig ist. Tippe danach auf „Weiter scannen“."
}
