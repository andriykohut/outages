package party.orlyk.outages.widget

import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/** The provider that the manifest declares for [PlaceWidget]; Glance handles every broadcast the system sends it. */
class PlaceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlaceWidget()
}
