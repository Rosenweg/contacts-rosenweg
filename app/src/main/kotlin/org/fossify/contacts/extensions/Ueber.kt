package org.fossify.contacts.extensions

import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.helpers.LICENSE_AUTOFITTEXTVIEW
import org.fossify.commons.helpers.LICENSE_GLIDE
import org.fossify.commons.helpers.LICENSE_GSON
import org.fossify.commons.helpers.LICENSE_INDICATOR_FAST_SCROLL
import org.fossify.commons.helpers.LICENSE_JODA
import org.fossify.commons.models.FAQItem
import org.fossify.commons.R as CommonsR
import org.fossify.contacts.BuildConfig
import org.fossify.contacts.R

/**
 * Ueber-Seite der App (Lizenzen und FAQ wie bisher). Aufgerufen aus dem Menue der Hauptansicht und
 * aus dem Rosenweg-Abschnitt der Einstellungen (RosenwegEinstellungen.einbinden).
 */
fun BaseSimpleActivity.launchAbout() {
    val licenses = LICENSE_JODA or LICENSE_GLIDE or LICENSE_GSON or LICENSE_INDICATOR_FAST_SCROLL or
        LICENSE_AUTOFITTEXTVIEW

    val faqItems = arrayListOf(
        FAQItem(R.string.faq_1_title, R.string.faq_1_text),
        FAQItem(CommonsR.string.faq_9_title_commons, CommonsR.string.faq_9_text_commons)
    )

    if (resources.getBoolean(CommonsR.bool.is_google_play_build)) {
        faqItems.add(FAQItem(CommonsR.string.faq_2_title_commons, CommonsR.string.faq_2_text_commons))
        faqItems.add(FAQItem(CommonsR.string.faq_6_title_commons, CommonsR.string.faq_6_text_commons))
        faqItems.add(FAQItem(CommonsR.string.faq_7_title_commons, CommonsR.string.faq_7_text_commons))
    }

    startAboutActivity(R.string.app_name, licenses, BuildConfig.VERSION_NAME, faqItems, true)
}
