/*
 * Copyright (C) 2017 Smap Consulting Pty Ltd
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package au.smap.fieldTask.fragments;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.location.Location;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.odk.collect.android.R;
import org.odk.collect.android.activities.AboutActivity;
import au.smap.fieldTask.activities.SmapMain;
import au.smap.fieldTask.viewmodels.SurveyDataViewModel;
import org.odk.collect.android.application.Collect;
import org.odk.collect.android.injection.DaggerUtils;
import au.smap.fieldTask.loaders.MapLocationObserver;
import au.smap.fieldTask.loaders.PointEntry;
import au.smap.fieldTask.loaders.SurveyData;
import au.smap.fieldTask.loaders.TaskEntry;
import org.odk.collect.androidshared.ui.FragmentFactoryBuilder;
import org.odk.collect.maps.traces.LineDescription;
import org.odk.collect.geo.GeoDependencyComponentProvider;
import org.odk.collect.geo.GeoUtils;
import org.odk.collect.location.tracker.LocationTracker;
import org.odk.collect.location.tracker.LocationTrackerKt;
import org.odk.collect.maps.MapFragment;
import org.odk.collect.maps.MapFragmentKt;
import org.odk.collect.maps.circles.CurrentLocationDelegate;
import org.odk.collect.maps.MapFragmentFactory;
import org.odk.collect.android.geo.MapFragmentFactoryImpl; // smap
import org.odk.collect.googlemaps.GoogleMapFragment; // smap
import org.odk.collect.maps.MapPoint;
import org.odk.collect.maps.markers.MarkerDescription;
import org.odk.collect.maps.markers.MarkerIconDescription;
import org.odk.collect.settings.keys.ProtectedProjectKeys;
import org.odk.collect.settings.keys.ProjectKeys;  // smap admin menu
import org.odk.collect.shared.settings.Settings;  // smap admin menu
import au.smap.fieldTask.preferences.AdminPreferencesActivitySmap;
import org.odk.collect.android.preferences.screens.ProjectPreferencesActivity;
import au.smap.fieldTask.utilities.KeyValueJsonFns;
import au.smap.fieldTask.utilities.Utilities;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import timber.log.Timber;

/**
 * Responsible for displaying tasks on the main fieldTask screen
 */
public class SmapTaskMapFragment extends Fragment {

    // Roughly a fingertip. Used to decide whether a long press landed on a task
    private static final double PRESS_TOLERANCE_PIXELS = 48;

    // Width of the world in metres per pixel at zoom 0 on the equator, for 256 pixel tiles
    private static final double EQUATOR_METRES_PER_PIXEL_AT_ZOOM_0 = 156543.03392;

    View rootView;

    private MapLocationObserver mo = null;
    private MapFragment mapFragment;
    private int polyFeatureId = -1;
    private Map<Integer, TaskEntry> markerTaskMap = new HashMap<>();
    // smap - the provider actually instantiated and the setting it was created for, recorded
    // when the fragment is created. The map-ready callback does not reliably fire for a fragment
    // added by reinitializeMap, so anything recorded only there can be left stale.
    private MapFragment createdMapFragment = null;
    private String createdBasemap = null;

    SurveyDataViewModel model;

    @Inject
    MapFragmentFactory mapFragmentFactory;

    // smap - replaces MapFragment's own GPS tracking, removed upstream
    private LocationTracker locationTracker;
    private CurrentLocationDelegate currentLocationDelegate = new CurrentLocationDelegate();

    /** smap - current fix as a MapPoint, replacing MapFragment#getGpsLocation */
    private MapPoint getCurrentMapPoint() {
        if (locationTracker == null) {
            return null;
        }
        org.odk.collect.location.Location currentLocation = LocationTrackerKt.getCurrentLocation(locationTracker);
        if (currentLocation == null) {
            return null;
        }
        return new MapPoint(
                currentLocation.getLatitude(),
                currentLocation.getLongitude(),
                currentLocation.getAltitude(),
                currentLocation.getAccuracy()
        );
    }

    public static SmapTaskMapFragment newInstance() {
        return new SmapTaskMapFragment();
    }

    public SmapTaskMapFragment() {
    }

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        DaggerUtils.getComponent(context).inject(this);
        getChildFragmentManager().setFragmentFactory(
            new FragmentFactoryBuilder()
                .forClass(MapFragment.class, () -> (Fragment) mapFragmentFactory.createMapFragment())
                .build()
        );
    }

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.ft_map_layout, container, false);
        setHasOptionsMenu(true);
        return rootView;
    }

    public SurveyDataViewModel getViewMode() {
        return ((SmapMain) getActivity()).getViewModel();
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        model = getViewMode();
        model.getSurveyData().observe(getViewLifecycleOwner(), surveyData -> {
            Timber.i("-------------------------------------- Task Map Fragment got Data ");
            setData(surveyData);
        });

        Fragment fragment = ((FragmentContainerView) view.findViewById(R.id.map_container)).getFragment();
        recordCreatedProvider((MapFragment) fragment);   // smap
        ((MapFragment) fragment).init(this::initMap, () -> {});
    }

    private void initMap(MapFragment map) {
        this.mapFragment = map;
        mapFragment.setLongPressListener(this::onMapLongPress);
        mapFragment.setFeatureClickListener(this::onFeatureClick);

        // smap - MapFragment no longer tracks GPS itself; drive the current location marker
        // from the geo module's LocationTracker instead
        locationTracker = ((GeoDependencyComponentProvider) requireContext().getApplicationContext())
                .getGeoDependencyComponent().getLocationTracker();
        // smap - fresh delegate per map; marker ids from a replaced map are not valid on the new one
        currentLocationDelegate = new CurrentLocationDelegate();
        GeoUtils.showCurrentLocation(mapFragment, locationTracker, currentLocationDelegate, false, point -> { });

        ImageButton locationButton = rootView.findViewById(R.id.show_location);
        locationButton.setOnClickListener(v -> {
            MapPoint gpsLocation = getCurrentMapPoint();
            if (gpsLocation != null) {
                map.zoomToCurrentLocation(gpsLocation);
            } else {
                Toast.makeText(getContext(), org.odk.collect.strings.R.string.waiting_for_location, Toast.LENGTH_SHORT).show();
            }
        });

        if (mo == null) {
            mo = new MapLocationObserver(getContext(), this);
        }

        // Refresh the data
        Intent intent = new Intent("org.smap.smapTask.refresh");
        LocalBroadcastManager.getInstance(Collect.getInstance()).sendBroadcast(intent);
        Timber.i("######## send org.smap.smapTask.refresh from smapTaskMapFragment");
    }

    @Override
    public void onDestroyView() {
        rootView = null;
        super.onDestroyView();
    }

    public void permissionsGranted() {
        // No-op: map abstraction handles location internally
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        menu.clear(); // smap - prevent duplicates from multiple fragments
        getActivity().getMenuInflater().inflate(R.menu.smap_menu_map, menu);
        super.onCreateOptionsMenu(menu, inflater);

        // smap - conditionally show admin menu
        Settings settings = DaggerUtils.getComponent(getContext()).settingsProvider().getUnprotectedSettings();
        boolean adminMenu = settings.getBoolean(ProjectKeys.KEY_SMAP_ODK_ADMIN_MENU);
        MenuItem adminItem = menu.findItem(R.id.menu_admin_preferences);
        if (adminItem != null) {
            adminItem.setVisible(adminMenu);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {

        int itemId = item.getItemId();

        if (itemId == R.id.menu_about) {
            Intent aboutIntent = new Intent(getActivity(), AboutActivity.class);
            startActivity(aboutIntent);
            return true;
        } else if (itemId == R.id.menu_general_preferences) {
            Intent ig = new Intent(getActivity(), ProjectPreferencesActivity.class);
            startActivity(ig);
            return true;
        } else if (itemId == R.id.menu_gettasks) {
            ((SmapMain) getActivity()).processGetTask(true);
            return true;
        } else if (itemId == R.id.menu_admin_preferences) {  // smap admin menu
            Settings adminSettings = DaggerUtils.getComponent(getContext()).settingsProvider().getProtectedSettings();
            String pw = adminSettings.getString(ProtectedProjectKeys.KEY_ADMIN_PW);
            if (pw == null || pw.isEmpty()) {
                Intent i = new Intent(getActivity(), AdminPreferencesActivitySmap.class);
                startActivity(i);
            } else {
                ((SmapMain) getActivity()).processAdminMenu();
            }
            return true;
        } else if (itemId == R.id.menu_history) {
            ((SmapMain) getActivity()).processHistory();
            return true;
        } else if (itemId == R.id.menu_exit) {
            ((SmapMain) getActivity()).exit();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
    }

    public void setData(SurveyData data) {
        if (data != null) {
            showTasks(data.tasks);
            showPoints(data.points);
        } else {
            clearTasks();
        }
    }

    @Override
    public void onResume() {
        Toolbar toolbar = (Toolbar) getActivity().findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(R.mipmap.ic_nav);
        if (createdBasemap != null) {
            String newBasemap = DaggerUtils.getComponent(getContext())
                .settingsProvider().getUnprotectedSettings()
                .getString(ProjectKeys.KEY_BASEMAP_SOURCE);
            if (!newBasemap.equals(createdBasemap) || !providerMatches(newBasemap)) {
                reinitializeMap();
                return; // initMap() will trigger refresh and loadData()
            }
        }
        model.loadData();   // Update the user trail display with latest points
        super.onResume();
    }

    /**
     * smap - true when the live child fragment is the provider the setting asks for.
     *
     * The bookkeeping used to live in initMap, the map-ready callback, which does not reliably
     * fire for a fragment added by reinitializeMap.  That left the recorded provider stale - the
     * setting said google while a Mapbox fragment was on screen - and the string comparison alone
     * never noticed, so the map stayed on the old provider until the activity was recreated.
     */
    private boolean providerMatches(String basemapSource) {
        if (createdMapFragment == null) {
            return true;
        }
        boolean mapboxWanted = MapFragmentFactoryImpl.isMapboxSource(basemapSource);
        boolean mapboxShown = !(createdMapFragment instanceof GoogleMapFragment);
        return mapboxWanted == mapboxShown;
    }

    /** smap - note the provider on screen as soon as it exists, before it is ready */
    private void recordCreatedProvider(MapFragment map) {
        createdMapFragment = map;
        createdBasemap = DaggerUtils.getComponent(getContext())
            .settingsProvider().getUnprotectedSettings()
            .getString(ProjectKeys.KEY_BASEMAP_SOURCE);
    }

    private void reinitializeMap() {
        mapFragment = null;
        polyFeatureId = -1;
        markerTaskMap.clear();
        Fragment newMapFrag = (Fragment) mapFragmentFactory.createMapFragment();
        getChildFragmentManager()
            .beginTransaction()
            .replace(R.id.map_container, newMapFrag)
            .commitNow();
        recordCreatedProvider((MapFragment) newMapFrag);   // smap
        ((MapFragment) newMapFrag).init(this::initMap, () -> {});
        super.onResume();
    }

    private void clearTasks() {
        if (mapFragment == null) return;
        for (int featureId : markerTaskMap.keySet()) {
            mapFragment.removeFeature(featureId);
        }
        markerTaskMap.clear();
    }

    private void showTasks(List<TaskEntry> data) {
        if (mapFragment == null) return;
        clearTasks();

        for (TaskEntry t : data) {
            if (t.type.equals("task")) {
                MapPoint point = getTaskMapPoint(t);
                if (point != null) {
                    int iconDrawable = getIconDrawable(t.taskStatus, t.repeat, t.locationTrigger != null, t.taskFinish);
                    MarkerDescription desc = new MarkerDescription(
                        point, false, MapFragment.IconAnchor.BOTTOM,
                        new MarkerIconDescription.DrawableResource(iconDrawable)
                    );
                    int featureId = MapFragmentKt.addMarker(mapFragment, desc);
                    markerTaskMap.put(featureId, t);
                }
            }
        }
    }

    private void showPoints(List<PointEntry> data) {
        if (mapFragment == null) return;
        if (polyFeatureId != -1) {
            mapFragment.removeFeature(polyFeatureId);
            polyFeatureId = -1;
        }
        List<MapPoint> points = new ArrayList<>();
        // Add in reverse order
        for (int i = data.size() - 1; i >= 0; i--) {
            points.add(new MapPoint(data.get(i).lat, data.get(i).lon));
        }
        polyFeatureId = mapFragment.addPolyLine(new LineDescription(points, null, null, false, false, false, true));
    }

    public void updatePath(MapPoint point) {
        if (mapFragment != null && polyFeatureId != -1) {
            mapFragment.appendPointToPolyLine(polyFeatureId, point);
        }
    }

    /*
     * Get the coordinates of the task
     */
    private MapPoint getTaskMapPoint(TaskEntry t) {
        double lat = (t.actLat == 0.0 && t.actLon == 0.0) ? t.schedLat : t.actLat;
        double lon = (t.actLat == 0.0 && t.actLon == 0.0) ? t.schedLon : t.actLon;
        return (lat != 0.0 || lon != 0.0) ? new MapPoint(lat, lon) : null;
    }

    /*
     * Get the drawable resource to represent the passed in task status
     */
    private int getIconDrawable(String status, boolean isRepeat, boolean hasTrigger, long taskFinish) {
        if (status.equals(Utilities.STATUS_T_REJECTED) || status.equals(Utilities.STATUS_T_CANCELLED)) {
            return R.drawable.form_state_rejected;
        } else if (status.equals(Utilities.STATUS_T_ACCEPTED)) {
            if (hasTrigger) {
                return R.drawable.form_state_triggered;
            } else if (isRepeat) {
                return R.drawable.form_state_repeat;
            } else if (taskFinish != 0 && taskFinish < (new Date()).getTime()) {
                return R.drawable.form_state_late;
            } else {
                return R.drawable.form_state_saved_circle;
            }
        } else if (status.equals(Utilities.STATUS_T_COMPLETE)) {
            return R.drawable.form_state_finalized_circle;
        } else if (status.equals(Utilities.STATUS_T_SUBMITTED)) {
            return R.drawable.form_state_submitted_circle;
        } else if (status.equals(Utilities.STATUS_T_NEW)) {
            return R.drawable.form_state_new;
        } else {
            Timber.i("Unknown task status: %s", status);
            return R.drawable.form_state_saved_circle;
        }
    }

    private void onMapLongPress(MapPoint point) {
        TaskEntry nearest = null;
        double nearestMetres = Double.MAX_VALUE;
        for (Map.Entry<Integer, TaskEntry> entry : markerTaskMap.entrySet()) {
            TaskEntry t = entry.getValue();
            MapPoint tp = getTaskMapPoint(t);
            if (tp != null) {
                float[] result = new float[1];
                Location.distanceBetween(point.latitude, point.longitude,
                        tp.latitude, tp.longitude, result);
                if (result[0] < nearestMetres) {
                    nearestMetres = result[0];
                    nearest = t;
                }
            }
        }

        if (nearest == null || nearestMetres > getPressToleranceMetres(point.latitude)) {
            return;         // Not pressed on a task, so there is nothing to start
        }

        Toast.makeText(getActivity(), "marker selected: " + nearest.name, Toast.LENGTH_LONG).show();
        if (nearest.locationTrigger != null) {
            Toast.makeText(
                getActivity(),
                getString(R.string.smap_must_start_from_nfc),
                Toast.LENGTH_LONG).show();
        } else {
            ((SmapMain) getActivity()).completeTask(nearest, false);
        }
    }

    /*
     * How far from a task a long press can land and still count as pressing it.
     *
     * A fixed distance on the ground will not do: zoomed out, a marker that is plainly visible
     * is kilometres away, and zoomed in a few metres covers the whole screen.  Work back from a
     * fingertip sized radius on screen instead, so the map behaves the same at any zoom.
     */
    private double getPressToleranceMetres(double latitude) {
        double metresPerPixel = EQUATOR_METRES_PER_PIXEL_AT_ZOOM_0
                * Math.cos(Math.toRadians(latitude))
                / Math.pow(2, mapFragment.getZoom());
        return PRESS_TOLERANCE_PIXELS * metresPerPixel;
    }

    private void onFeatureClick(int featureId) {
        TaskEntry t = markerTaskMap.get(featureId);
        if (t != null) {
            String taskTime = Utilities.getTaskTime(t.taskStatus, t.actFinish, t.taskStart);
            String addressText = KeyValueJsonFns.getValues(t.taskAddress);
            Toast.makeText(getActivity(), t.name + "\n" + taskTime + "\n" + addressText, Toast.LENGTH_SHORT).show();
        }
    }

    public void locateTask(TaskEntry task) {
        if (mapFragment != null) {
            mapFragment.zoomToPoint(new MapPoint(task.schedLat, task.schedLon), 16.0, true);
        }
    }
}
