package org.odk.collect.android.geo

import org.odk.collect.googlemaps.GoogleMapFragment
import org.odk.collect.maplibre.MapLibreMapFragment
import org.odk.collect.maps.MapFragment
import org.odk.collect.maps.MapFragmentFactory
import org.odk.collect.settings.SettingsProvider
import org.odk.collect.settings.keys.ProjectKeys
import org.odk.collect.settings.keys.ProjectKeys.KEY_BASEMAP_SOURCE

class MapFragmentFactoryImpl(private val settingsProvider: SettingsProvider) : MapFragmentFactory {

    override fun createMapFragment(): MapFragment {
        val settings = settingsProvider.getUnprotectedSettings()
        val basemapSource = settings.getString(KEY_BASEMAP_SOURCE)
        return if (basemapSource != null && isMapboxSource(basemapSource)) {
            MapLibreMapFragment(basemapSource)
        } else {
            GoogleMapFragment()
        }
    }

    companion object {

        /**
         * smap - which family of fragment a basemap source needs (MapLibre or Google).  Exposed so
         * a caller holding a live MapFragment can tell whether it still matches the setting.
         */
        @JvmStatic
        fun isMapboxSource(source: String?): Boolean = when (source) {
            ProjectKeys.BASEMAP_SOURCE_MAPBOX,
            ProjectKeys.BASEMAP_SOURCE_OSM,
            ProjectKeys.BASEMAP_SOURCE_USGS,
            ProjectKeys.BASEMAP_SOURCE_CARTO -> true
            else -> false
        }
    }
}
