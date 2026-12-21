package com.meld

import io.sentry.EventProcessor
import io.sentry.Hint
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions

/**
 * Sends [MeldReports] to Sentry, for the platform to call once Sentry runs: only then is the SDK there, and
 * only then has the user agreed to reports. They are warnings, told apart by the `meld.area` tag; the text
 * of every error in the chain goes through [scrubReportText] first.
 */
fun sendMeldReportsToSentry() {
    MeldReports.sink = { error, area ->
        if (Sentry.isEnabled()) {
            Sentry.withScope { scope ->
                scope.level = SentryLevel.WARNING
                scope.setTag("meld.area", area)
                scope.setTag("meld.handled", "true")
                scope.addEventProcessor(
                    object : EventProcessor {
                        override fun process(
                            event: SentryEvent,
                            hint: Hint,
                        ): SentryEvent {
                            event.exceptions?.forEach { exception -> exception.value = exception.value?.let(::scrubReportText) }
                            return event
                        }
                    },
                )
                Sentry.captureException(error)
            }
        }
    }
}

/** When Sentry is switched off. */
fun stopMeldReports() {
    MeldReports.sink = null
}

/**
 * For the platform to call last, once it has set its own Sentry options: from then on only what is Meld's
 * is sent. The app under Meld reports every crash, hang and playback error of its own, and the diagnostics
 * of its YouTube playback as logs; those are for its developers, who do not read Meld's Sentry, and they
 * used up the month's allowance in days. The sessions are not events and still go, so the share of runs
 * that crash stays visible for every release.
 */
fun sendOnlyMeldToSentry(options: SentryOptions) {
    val before = options.beforeSend
    options.beforeSend =
        SentryOptions.BeforeSendCallback { event, hint ->
            when {
                !isMeldEvent(event) -> null
                before == null -> event
                else -> before.execute(event, hint)
            }
        }
    options.logs.isEnabled = false
}

/** [event] as [isMeldsToReport] reads it: its tags, and every frame of every exception in it. */
internal fun isMeldEvent(event: SentryEvent): Boolean =
    isMeldsToReport(
        tag = event::getTag,
        frames =
            event.exceptions
                .orEmpty()
                .asSequence()
                .flatMap { it.stacktrace?.frames.orEmpty() }
                .map { it.module to it.function },
    )
