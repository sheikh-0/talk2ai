package app.talk2ai.actions

import app.talk2ai.settings.SpeechLanguage

/** Local messages, spoken in the selected reply language. Never include contact or route data. */
internal class HandoffText(val carWaze: String, val callPending: String, val alertsOff: String)

internal fun handoffText(language: SpeechLanguage) = when (language) {
    SpeechLanguage.ENGLISH -> HandoffText(
        "Android Auto chooses the map app. It may open a different app instead of Waze.",
        "WhatsApp call pending. When parked, unlock your phone and tap the Talk2AI notification within one minute.",
        "The WhatsApp call hasn't started. Notifications are off. When parked, open Talk2AI on your phone and try again.",
    )
    SpeechLanguage.RUSSIAN -> HandoffText(
        "Навигатор выбирает Android Auto. Вместо Waze может открыться другое приложение.",
        "Звонок в WhatsApp ждёт подтверждения. На парковке разблокируйте телефон и нажмите на уведомление Talk2AI в течение минуты.",
        "Звонок в WhatsApp не начался. Уведомления отключены. На парковке откройте Talk2AI на телефоне и повторите запрос.",
    )
    SpeechLanguage.HEBREW -> HandoffText(
        "Android Auto בוחר את אפליקציית הניווט. ייתכן שתיפתח אפליקציה אחרת במקום Waze.",
        "השיחה בוואטסאפ ממתינה לאישור. בחניה, פתחו את נעילת הטלפון ולחצו על ההתראה של Talk2AI תוך דקה.",
        "השיחה בוואטסאפ לא התחילה. ההתראות כבויות. בחניה, פתחו את Talk2AI בטלפון ונסו שוב.",
    )
    SpeechLanguage.UKRAINIAN -> HandoffText(
        "Навігатор обирає Android Auto. Замість Waze може відкритися інший застосунок.",
        "Дзвінок у WhatsApp чекає на підтвердження. На стоянці розблокуйте телефон і натисніть сповіщення Talk2AI протягом хвилини.",
        "Дзвінок у WhatsApp не розпочато. Сповіщення вимкнено. На стоянці відкрийте Talk2AI на телефоні й повторіть запит.",
    )
    SpeechLanguage.GERMAN -> HandoffText(
        "Android Auto wählt die Navi-App. Es kann sich eine andere App als Waze öffnen.",
        "Der WhatsApp-Anruf wartet auf Bestätigung. Entriegle nach dem Parken das Handy und tippe innerhalb einer Minute auf die Talk2AI-Benachrichtigung.",
        "Der WhatsApp-Anruf wurde nicht gestartet. Benachrichtigungen sind aus. Öffne nach dem Parken Talk2AI auf dem Handy und versuche es erneut.",
    )
    SpeechLanguage.FRENCH -> HandoffText(
        "Android Auto choisit l’application de navigation. Une autre application que Waze peut s’ouvrir.",
        "L’appel WhatsApp attend votre confirmation. Une fois garé, déverrouillez le téléphone et touchez la notification Talk2AI dans la minute.",
        "L’appel WhatsApp n’a pas démarré. Les notifications sont désactivées. Une fois garé, ouvrez Talk2AI sur le téléphone et réessayez.",
    )
    SpeechLanguage.PORTUGUESE -> HandoffText(
        "O Android Auto escolhe a aplicação de navegação. Pode abrir outra em vez do Waze.",
        "A chamada do WhatsApp aguarda confirmação. Depois de estacionar, desbloqueie o telemóvel e toque na notificação do Talk2AI no prazo de um minuto.",
        "A chamada do WhatsApp não foi iniciada. As notificações estão desativadas. Depois de estacionar, abra o Talk2AI no telemóvel e tente novamente.",
    )
    SpeechLanguage.SPANISH -> HandoffText(
        "Android Auto elige la aplicación de navegación. Puede abrir otra en lugar de Waze.",
        "La llamada de WhatsApp espera confirmación. Cuando aparques, desbloquea el teléfono y toca la notificación de Talk2AI en el plazo de un minuto.",
        "La llamada de WhatsApp no se ha iniciado. Las notificaciones están desactivadas. Cuando aparques, abre Talk2AI en el teléfono e inténtalo de nuevo.",
    )
}
