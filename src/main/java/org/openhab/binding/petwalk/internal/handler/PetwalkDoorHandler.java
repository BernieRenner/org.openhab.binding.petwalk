/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.petwalk.internal.handler;

import static org.openhab.binding.petwalk.internal.PetwalkBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.petwalk.internal.PetwalkException;
import org.openhab.binding.petwalk.internal.cloud.CognitoAuthenticator;
import org.openhab.binding.petwalk.internal.cloud.PetwalkAuthenticationException;
import org.openhab.binding.petwalk.internal.cloud.PetwalkCloudApi;
import org.openhab.binding.petwalk.internal.cloud.PetwalkCloudConnector;
import org.openhab.binding.petwalk.internal.config.DoorConfiguration;
import org.openhab.binding.petwalk.internal.discovery.PetwalkPetDiscoveryService;
import org.openhab.binding.petwalk.internal.local.PetwalkLocalApi;
import org.openhab.binding.petwalk.internal.local.PetwalkWebSocket;
import org.openhab.binding.petwalk.internal.model.DoorEvent;
import org.openhab.binding.petwalk.internal.model.DoorFlags;
import org.openhab.binding.petwalk.internal.model.PetInfo;
import org.openhab.binding.petwalk.internal.model.PetwalkJson;
import org.openhab.binding.petwalk.internal.model.PetwalkJson.WsMessage;
import org.openhab.binding.petwalk.internal.model.UpdateState;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Handler of a petWALK door. Talks to the door locally (official REST API for door/system/modes, WebSocket for live
 * values and advanced settings) and optionally polls pet events from the petWALK cloud. It is a bridge (without a
 * parent) so that pets can be separate things.
 *
 * @author Bernhard Renner - Initial contribution
 */
@NonNullByDefault
public class PetwalkDoorHandler extends BaseBridgeHandler
        implements PetwalkWebSocket.Listener, PetwalkCloudConnector.Listener {

    private static final int REFRESH_DELAY_SECONDS = 2;
    private static final int MIN_POLL_INTERVAL = 5;
    private static final int MIN_EVENT_INTERVAL = 30;
    /** Re-read interval while the WebSocket is live; must stay below the WebSocket idle timeout. */
    private static final Duration CONSISTENCY_INTERVAL = Duration.ofMinutes(5);
    /** Measured: the door reports "open" ~3 s and "closed" ~10-20 s after the command. */
    private static final int[] DOOR_FOLLOW_UP_SECONDS = { 5, 15, 25 };

    /** Device value key -> channel (group#id) for plain numeric settings. */
    private static final Map<String, String> NUMBER_SETTINGS = Map.of( //
            "clb_cfg_door_angle", CHANNEL_DOOR_ANGLE, //
            "clb_cfg_volume", CHANNEL_VOLUME);
    private static final Map<String, String> PERCENT_SETTINGS = Map.of( //
            "clb_cfg_sens_in", CHANNEL_SENSITIVITY_IN, //
            "clb_cfg_sens_out", CHANNEL_SENSITIVITY_OUT, //
            "clb_cfg_sens_rain", CHANNEL_RAIN_SENSITIVITY, //
            "clb_cfg_brightness", CHANNEL_BRIGHTNESS_THRESHOLD, //
            "clb_cfg_led_brightness", CHANNEL_LED_BRIGHTNESS);
    private static final Map<String, String> SCHEDULE_SETTINGS = Map.of( //
            "clb_cfg_time_in_on", CHANNEL_TIME_IN_ON, //
            "clb_cfg_time_in_off", CHANNEL_TIME_IN_OFF, //
            "clb_cfg_time_out_on", CHANNEL_TIME_OUT_ON, //
            "clb_cfg_time_out_off", CHANNEL_TIME_OUT_OFF);
    private static final Map<String, String> REST_MODES = Map.of( //
            PetwalkLocalApi.MODE_MOTION_IN, CHANNEL_MOTION_IN, //
            PetwalkLocalApi.MODE_MOTION_OUT, CHANNEL_MOTION_OUT, //
            PetwalkLocalApi.MODE_RFID, CHANNEL_RFID, //
            PetwalkLocalApi.MODE_TIME, CHANNEL_TIME, //
            PetwalkLocalApi.MODE_BRIGHTNESS_SENSOR, CHANNEL_BRIGHTNESS_SENSOR);

    private final Logger logger = LoggerFactory.getLogger(PetwalkDoorHandler.class);
    private final HttpClient httpClient;
    private final WebSocketClient webSocketClient;
    private final Object pollLock = new Object();

    private DoorConfiguration config = new DoorConfiguration();
    private @Nullable PetwalkLocalApi localApi;
    private @Nullable PetwalkWebSocket webSocket;
    private @Nullable ScheduledFuture<?> pollJob;
    private @Nullable ScheduledFuture<?> refreshJob;
    private @Nullable ScheduledFuture<?> cloudJob;
    private @Nullable PetwalkCloudConnector cloud;
    private @Nullable PetwalkPetDiscoveryService petDiscovery;

    private final Map<String, JsonElement> deviceValues = new ConcurrentHashMap<>();
    private final Map<String, PetInfo> pets = new ConcurrentHashMap<>();
    private final Map<String, DoorEvent> lastPassagePerPet = new ConcurrentHashMap<>();
    private volatile @Nullable String cloudError;
    private volatile boolean cloudLoginRejected;
    private volatile boolean cloudPolled;
    private volatile @Nullable String restError;
    private volatile @Nullable String webSocketError;
    private volatile boolean restUnreachableLogged;
    private volatile boolean disposed;
    private volatile Instant lastDeviceInfoRequest = Instant.EPOCH;
    private volatile Instant lastRestRead = Instant.EPOCH;

    public PetwalkDoorHandler(Bridge bridge, HttpClient httpClient, WebSocketClient webSocketClient) {
        super(bridge);
        this.httpClient = httpClient;
        this.webSocketClient = webSocketClient;
    }

    // ---- lifecycle ----

    @Override
    public void initialize() {
        config = getConfigAs(DoorConfiguration.class);
        deviceValues.clear();
        lastPassagePerPet.clear();
        restError = null;
        webSocketError = null;
        restUnreachableLogged = false;
        cloudError = null;
        cloudLoginRejected = false;
        cloudPolled = false;

        if (!config.hasHost() && !config.hasCloud()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR,
                    "Configure the host of the petWALK.control module and/or the petWALK cloud account.");
            return;
        }
        if (config.hasHost()) {
            String host = config.host.trim();
            localApi = new PetwalkLocalApi(httpClient, host, config.restPort);
            webSocket = config.useWebSocket ? new PetwalkWebSocket(webSocketClient, host, config.wsPort, this) : null;
        } else {
            localApi = null;
            webSocket = null;
        }
        if (config.hasCloud()) {
            CognitoAuthenticator authenticator = new CognitoAuthenticator(httpClient, COGNITO_REGION,
                    COGNITO_USER_POOL_ID, COGNITO_CLIENT_ID, config.cloudUsername, config.cloudPassword);
            String clientVersion = config.clientVersion.isBlank() ? DEFAULT_CLIENT_VERSION
                    : config.clientVersion.trim();
            cloud = new PetwalkCloudConnector(
                    new PetwalkCloudApi(httpClient, authenticator, CLOUD_BASE_URL, clientVersion), config.deviceId,
                    config.historyDays);
        } else {
            cloud = null;
        }

        updateStatus(ThingStatus.UNKNOWN);
        disposed = false;
        lastDeviceInfoRequest = Instant.EPOCH;
        lastRestRead = Instant.EPOCH;
        int interval = Math.max(MIN_POLL_INTERVAL, config.pollInterval);
        pollJob = scheduler.scheduleWithFixedDelay(() -> poll(false), 0, interval, TimeUnit.SECONDS);
        if (cloud != null) {
            // short delay: the local DeviceInfo provides the device name used to find the door in the account
            cloudJob = scheduler.scheduleWithFixedDelay(this::pollCloud, 5,
                    Math.max(MIN_EVENT_INTERVAL, config.eventInterval), TimeUnit.SECONDS);
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        ScheduledFuture<?> job = pollJob;
        if (job != null) {
            job.cancel(true);
            pollJob = null;
        }
        ScheduledFuture<?> cloudPoll = cloudJob;
        if (cloudPoll != null) {
            cloudPoll.cancel(true);
            cloudJob = null;
        }
        cloud = null;
        ScheduledFuture<?> refresh = refreshJob;
        if (refresh != null) {
            refresh.cancel(true);
            refreshJob = null;
        }
        PetwalkWebSocket ws = webSocket;
        if (ws != null) {
            ws.close();
            webSocket = null;
        }
        localApi = null;
        super.dispose();
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return Set.of(PetwalkPetDiscoveryService.class);
    }

    // ---- polling ----

    /**
     * @param force true to read everything now (after commands or REFRESH), false for the periodic check
     */
    private void poll(boolean force) {
        synchronized (pollLock) {
            if (disposed) {
                return;
            }
            try {
                pollInternal(force);
            } catch (RuntimeException e) {
                logger.warn("Unexpected error while polling door {}: {}", getThing().getUID(), e.getMessage(), e);
            }
        }
    }

    /**
     * Firmware 0.1.48 (WebSocket 2.0.0) pushes every change of the door position and of all settings immediately
     * and keeps the connection open. With a live WebSocket the door is therefore only re-read every
     * {@link #CONSISTENCY_INTERVAL}, which also keeps the connection from idling out. Without WebSocket the REST
     * API is polled every poll interval.
     */
    private void pollInternal(boolean force) {
        PetwalkLocalApi api = localApi;
        if (api == null) {
            updateDoorStatus();
            return;
        }
        Instant now = Instant.now();

        boolean webSocketLive = false;
        PetwalkWebSocket ws = webSocket;
        if (ws != null) {
            try {
                boolean wasConnected = ws.isConnected();
                if (!wasConnected) {
                    ws.connect();
                }
                if (force || !wasConnected || lastDeviceInfoRequest.plus(CONSISTENCY_INTERVAL).isBefore(now)) {
                    ws.requestDeviceInfo();
                    lastDeviceInfoRequest = now;
                }
                webSocketError = null;
                webSocketLive = true;
            } catch (PetwalkException e) {
                logger.debug("WebSocket of door {} not available: {}", getThing().getUID(), e.getMessage());
                webSocketError = e.getMessage();
                ws.close();
            }
        }

        if (force || !webSocketLive || lastRestRead.plus(CONSISTENCY_INTERVAL).isBefore(now)) {
            try {
                applyRestStates(api.getStates());
                applyRestModes(api.getModes());
                lastRestRead = now;
                restError = null;
                restUnreachableLogged = false;
            } catch (PetwalkException e) {
                restError = e.getMessage();
                if (!restUnreachableLogged) {
                    logger.debug("REST API of door {} not available: {}", getThing().getUID(), e.getMessage());
                    restUnreachableLogged = true;
                }
            }
        }
        updateDoorStatus();
    }

    private boolean isWebSocketLive() {
        PetwalkWebSocket ws = webSocket;
        return ws != null && ws.isConnected();
    }

    /**
     * The local connection determines the status. Cloud problems are only shown as description, unless the door is
     * configured for cloud events only.
     */
    private synchronized void updateDoorStatus() {
        if (disposed) {
            return;
        }
        String cloudProblem = cloudError;
        if (localApi == null) {
            if (cloudProblem != null) {
                updateStatus(ThingStatus.OFFLINE, cloudLoginRejected ? ThingStatusDetail.CONFIGURATION_ERROR
                        : ThingStatusDetail.COMMUNICATION_ERROR, cloudProblem);
            } else if (cloudPolled) {
                updateStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE, "Cloud events only (no host configured)");
            }
            return;
        }
        String rest = restError;
        boolean webSocketOk = webSocket != null && webSocketError == null;
        if (rest == null || webSocketOk) {
            List<String> notes = new ArrayList<>();
            if (rest != null) {
                notes.add("Local REST API not reachable - enable it in the petWALK app (Advanced Settings > REST API)");
            }
            if (cloudProblem != null) {
                notes.add("Cloud: " + cloudProblem);
            }
            if (notes.isEmpty()) {
                updateStatus(ThingStatus.ONLINE);
            } else {
                updateStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE, String.join("; ", notes));
            }
        } else {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, rest);
        }
    }

    // ---- cloud ----

    private void pollCloud() {
        PetwalkCloudConnector connector = cloud;
        if (connector == null || disposed) {
            return;
        }
        try {
            connector.poll(getThingName(), this);
            long deviceId = connector.getDeviceId();
            if (deviceId > 0 && !String.valueOf(deviceId).equals(getThing().getProperties().get(PROPERTY_DEVICE_ID))) {
                updateProperty(PROPERTY_DEVICE_ID, String.valueOf(deviceId));
            }
            cloudError = null;
            cloudPolled = true;
        } catch (PetwalkAuthenticationException e) {
            // do not retry: repeated failed logins could lock the account
            logger.warn("petWALK cloud login for door {} failed: {}", getThing().getUID(), e.getMessage());
            cloudError = e.getMessage();
            cloudLoginRejected = true;
            ScheduledFuture<?> job = cloudJob;
            if (job != null) {
                job.cancel(false);
                cloudJob = null;
            }
        } catch (PetwalkException e) {
            logger.debug("petWALK cloud poll for door {} failed: {}", getThing().getUID(), e.getMessage());
            cloudError = e.getMessage();
        } catch (RuntimeException e) {
            logger.warn("Unexpected error while polling the petWALK cloud: {}", e.getMessage(), e);
        }
        updateDoorStatus();
    }

    @Override
    public void onCloudEvents(List<DoorEvent> events, boolean history) {
        handleCloudEvents(events, history);
    }

    @Override
    public void onUpdateState(UpdateState state) {
        applyUpdateState(state);
    }

    /**
     * Schedules a single extra poll. Requests while one is pending are coalesced (openHAB sends a REFRESH for every
     * linked channel at start-up).
     */
    private synchronized void scheduleRefresh(int delaySeconds) {
        ScheduledFuture<?> job = refreshJob;
        if (job != null && !job.isDone()) {
            return;
        }
        refreshJob = scheduler.schedule(() -> poll(true), delaySeconds, TimeUnit.SECONDS);
    }

    // ---- REST values ----

    private void applyRestStates(JsonObject states) {
        logger.trace("Door {} states: {}", getThing().getUID(), states);
        JsonElement door = states.get(PetwalkLocalApi.STATE_DOOR);
        if (door != null) {
            updateDoorState(PetwalkJson.asString(door));
        }
        JsonElement system = states.get(PetwalkLocalApi.STATE_SYSTEM);
        if (system != null) {
            updateState(channel(GROUP_CONTROL, CHANNEL_SYSTEM), onOff(PetwalkJson.asBoolean(system)));
        }
    }

    private void applyRestModes(JsonObject modes) {
        logger.trace("Door {} modes: {}", getThing().getUID(), modes);
        REST_MODES.forEach((key, channelId) -> {
            JsonElement value = modes.get(key);
            if (value != null) {
                updateState(channel(GROUP_MODES, channelId), onOff(PetwalkJson.asBoolean(value)));
            }
        });
    }

    private void updateDoorState(@Nullable String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        switch (value) {
            case "open" -> {
                updateState(channel(GROUP_CONTROL, CHANNEL_DOOR), OnOffType.ON);
                updateState(channel(GROUP_CONTROL, CHANNEL_DOOR_STATE), OpenClosedType.OPEN);
            }
            case "closed", "close" -> {
                updateState(channel(GROUP_CONTROL, CHANNEL_DOOR), OnOffType.OFF);
                updateState(channel(GROUP_CONTROL, CHANNEL_DOOR_STATE), OpenClosedType.CLOSED);
            }
            default -> {
                logger.debug("Door {} reports unknown door position '{}'", getThing().getUID(), raw);
                updateState(channel(GROUP_CONTROL, CHANNEL_DOOR_STATE), UnDefType.UNDEF);
            }
        }
    }

    // ---- WebSocket values ----

    @Override
    public void onWebSocketMessage(WsMessage message) {
        Map<String, JsonElement> info = message.deviceInfo();
        if (info != null) {
            applyDeviceInfo(info);
        }
        if (!message.updates().isEmpty()) {
            logger.debug("Door {} pushed {}", getThing().getUID(), message.updates());
            applyDeviceValues(message.updates());
            if (message.updates().containsKey(DoorFlags.KEY) && localApi != null) {
                // the modes of the REST API are derived from the flags - re-read them
                scheduleRefresh(1);
            }
        }
        message.commandResponses().forEach((function, response) -> logger.debug("Door {} response to {}: {}",
                getThing().getUID(), function, response));
        message.errors().forEach(error -> logger.debug("Door {} reported error {}", getThing().getUID(), error));
    }

    @Override
    public void onWebSocketDisconnected(String reason) {
        logger.debug("WebSocket of door {} disconnected: {}", getThing().getUID(), reason);
        webSocketError = reason;
        if (localApi != null && restError != null) {
            updateDoorStatus();
        }
    }

    private void applyDeviceInfo(Map<String, JsonElement> info) {
        String wsVersion = PetwalkJson.asString(info.get("ws_version"));
        PetwalkWebSocket ws = webSocket;
        if (ws != null && wsVersion != null) {
            ws.setProtocolVersion(wsVersion);
        }
        Map<String, String> properties = editProperties();
        putIfPresent(properties, PROPERTY_SERIAL, info.get("serial"));
        putIfPresent(properties, PROPERTY_THING_NAME, info.get("device_name"));
        putIfPresent(properties, Thing.PROPERTY_FIRMWARE_VERSION, info.get("sw_version"));
        putIfPresent(properties, PROPERTY_WS_VERSION, info.get("ws_version"));
        putIfPresent(properties, PROPERTY_IP_ADDRESS, info.get("clb_state_ip"));
        if (!properties.equals(getThing().getProperties())) {
            updateProperties(properties);
        }
        applyDeviceValues(info);
    }

    private void putIfPresent(Map<String, String> properties, String name, @Nullable JsonElement value) {
        String text = PetwalkJson.asString(value);
        if (text != null && !text.isBlank()) {
            properties.put(name, text);
        }
    }

    private void applyDeviceValues(Map<String, JsonElement> values) {
        values.forEach((key, value) -> {
            deviceValues.put(key, value);
            try {
                applyDeviceValue(key, value);
            } catch (RuntimeException e) {
                logger.debug("Cannot apply device value {}={}: {}", key, value, e.getMessage());
            }
        });
    }

    private void applyDeviceValue(String key, JsonElement value) {
        switch (key) {
            case "clb_state_door_pos" -> updateDoorState(PetwalkJson.asString(value));
            case "clb_state_opmode" ->
                updateState(channel(GROUP_CONTROL, CHANNEL_SYSTEM), onOff(PetwalkJson.asBoolean(value)));
            case DoorFlags.KEY -> {
                Integer flags = PetwalkJson.asInt(value);
                if (flags != null) {
                    logger.debug("Door {} flags {}: {}", getThing().getUID(), flags, DoorFlags.describe(flags));
                    updateState(channel(GROUP_MODES, CHANNEL_RAIN_SENSOR),
                            OnOffType.from(DoorFlags.isSet(flags, DoorFlags.RAIN)));
                    updateState(channel(GROUP_MODES, CHANNEL_MUTE),
                            OnOffType.from(DoorFlags.isSet(flags, DoorFlags.MUTE)));
                }
            }
            case "clb_cfg_open_time" -> {
                Integer seconds = PetwalkJson.asInt(value);
                updateState(channel(GROUP_SETTINGS, CHANNEL_OPEN_TIME),
                        seconds == null ? UnDefType.UNDEF : new QuantityType<>(seconds, Units.SECOND));
            }
            case "clb_state_power" -> updateState(channel(GROUP_STATUS, CHANNEL_POWER_SOURCE), string(value));
            case "clb_state_sense_raining" -> updateState(channel(GROUP_STATUS, CHANNEL_RAIN_STATE), string(value));
            case "clb_state_error" -> updateState(channel(GROUP_STATUS, CHANNEL_ERROR_CODE), number(value));
            case "clb_state_alarm" -> updateState(channel(GROUP_STATUS, CHANNEL_ALARM), number(value));
            case PetwalkJson.KEY_PETS, PetwalkJson.KEY_COMPONENTS -> updatePets(PetwalkJson
                    .parsePets(deviceValues.get(PetwalkJson.KEY_PETS), deviceValues.get(PetwalkJson.KEY_COMPONENTS)));
            default -> {
                String numberChannel = NUMBER_SETTINGS.get(key);
                String percentChannel = PERCENT_SETTINGS.get(key);
                String scheduleChannel = SCHEDULE_SETTINGS.get(key);
                if (numberChannel != null) {
                    updateState(channel(GROUP_SETTINGS, numberChannel), number(value));
                } else if (percentChannel != null) {
                    Integer percent = PetwalkJson.asInt(value);
                    updateState(channel(GROUP_SETTINGS, percentChannel), percent == null ? UnDefType.UNDEF
                            : new PercentType(Math.max(0, Math.min(100, percent))));
                } else if (scheduleChannel != null) {
                    Integer minutes = PetwalkJson.asInt(value);
                    updateState(channel(GROUP_SCHEDULE, scheduleChannel),
                            minutes == null ? UnDefType.UNDEF : new StringType(PetwalkJson.minutesToTime(minutes)));
                }
            }
        }
    }

    // ---- commands ----

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            if (GROUP_EVENTS.equals(channelUID.getGroupId())) {
                return;
            }
            scheduleRefresh(0);
            return;
        }
        String channelId = channelUID.getIdWithoutGroup();
        scheduler.execute(() -> executeCommand(channelId, command));
    }

    private void executeCommand(String channelId, Command command) {
        try {
            switch (channelId) {
                case CHANNEL_DOOR -> setDoor(toBoolean(command));
                case CHANNEL_SYSTEM -> requireLocalApi().setState(PetwalkLocalApi.STATE_SYSTEM,
                        toBoolean(command) ? "on" : "off");
                case CHANNEL_MOTION_IN -> requireLocalApi().setMode(PetwalkLocalApi.MODE_MOTION_IN, toBoolean(command));
                case CHANNEL_MOTION_OUT ->
                    requireLocalApi().setMode(PetwalkLocalApi.MODE_MOTION_OUT, toBoolean(command));
                case CHANNEL_RFID -> requireLocalApi().setMode(PetwalkLocalApi.MODE_RFID, toBoolean(command));
                case CHANNEL_TIME -> requireLocalApi().setMode(PetwalkLocalApi.MODE_TIME, toBoolean(command));
                case CHANNEL_BRIGHTNESS_SENSOR ->
                    requireLocalApi().setMode(PetwalkLocalApi.MODE_BRIGHTNESS_SENSOR, toBoolean(command));
                case CHANNEL_RAIN_SENSOR -> setFlag(DoorFlags.RAIN, toBoolean(command));
                case CHANNEL_MUTE -> setFlag(DoorFlags.MUTE, toBoolean(command));
                case CHANNEL_OPEN_TIME -> putValue("clb_cfg_open_time", clamp(toSeconds(command), 2, 99));
                case CHANNEL_DOOR_ANGLE -> putValue("clb_cfg_door_angle", clamp(toInt(command), 2, 99));
                case CHANNEL_SENSITIVITY_IN -> putValue("clb_cfg_sens_in", clamp(toInt(command), 0, 100));
                case CHANNEL_SENSITIVITY_OUT -> putValue("clb_cfg_sens_out", clamp(toInt(command), 0, 100));
                case CHANNEL_RAIN_SENSITIVITY -> putValue("clb_cfg_sens_rain", clamp(toInt(command), 0, 100));
                case CHANNEL_BRIGHTNESS_THRESHOLD -> putValue("clb_cfg_brightness", clamp(toInt(command), 0, 100));
                case CHANNEL_LED_BRIGHTNESS -> putValue("clb_cfg_led_brightness", clamp(toInt(command), 2, 100));
                case CHANNEL_VOLUME -> putValue("clb_cfg_volume", clamp(toInt(command), 0, 4));
                case CHANNEL_TIME_IN_ON -> putValue("clb_cfg_time_in_on", toMinutes(command));
                case CHANNEL_TIME_IN_OFF -> putValue("clb_cfg_time_in_off", toMinutes(command));
                case CHANNEL_TIME_OUT_ON -> putValue("clb_cfg_time_out_on", toMinutes(command));
                case CHANNEL_TIME_OUT_OFF -> putValue("clb_cfg_time_out_off", toMinutes(command));
                default -> {
                    logger.debug("Channel {} of door {} is read-only", channelId, getThing().getUID());
                    return;
                }
            }
            afterCommand(channelId);
        } catch (PetwalkException e) {
            logger.warn("Command {} for channel {} of door {} failed: {}", command, channelId, getThing().getUID(),
                    e.getMessage());
            scheduleRefresh(0);
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid command {} for channel {} of door {}: {}", command, channelId, getThing().getUID(),
                    e.getMessage());
        }
    }

    /**
     * Makes sure the result of a command becomes visible. With a live WebSocket the door pushes door position and
     * setting changes itself; REST mode changes are re-read because their push (clb_cfg_flags) is not verified yet.
     * The door state is never set optimistically: closing takes 10-20 s and a guess would make the switch flicker.
     */
    private void afterCommand(String channelId) {
        boolean pushExpected = isWebSocketLive();
        if (CHANNEL_DOOR.equals(channelId)) {
            if (!pushExpected) {
                for (int delay : DOOR_FOLLOW_UP_SECONDS) {
                    scheduler.schedule(() -> poll(true), delay, TimeUnit.SECONDS);
                }
            }
        } else if (!pushExpected || REST_MODES.containsValue(channelId) || CHANNEL_SYSTEM.equals(channelId)) {
            scheduleRefresh(REFRESH_DELAY_SECONDS);
        }
    }

    private void setDoor(boolean open) throws PetwalkException {
        PetwalkLocalApi api = requireLocalApi();
        if (open) {
            api.setState(PetwalkLocalApi.STATE_DOOR, "open");
        } else {
            try {
                // documented value
                api.setState(PetwalkLocalApi.STATE_DOOR, "closed");
            } catch (PetwalkException e) {
                if (e.getHttpStatus() < 400 || e.getHttpStatus() >= 500) {
                    throw e;
                }
                // value used by pypetwalk
                logger.debug("Door rejected 'closed' ({}), trying 'close'", e.getMessage());
                api.setState(PetwalkLocalApi.STATE_DOOR, "close");
            }
        }
    }

    private void setFlag(int bit, boolean on) throws PetwalkException {
        Integer flags = PetwalkJson.asInt(deviceValues.get(DoorFlags.KEY));
        if (flags == null) {
            throw new PetwalkException("Current flags are not known yet (WebSocket not connected?)");
        }
        int updated = DoorFlags.with(flags, bit, on);
        putValue(DoorFlags.KEY, updated);
        deviceValues.put(DoorFlags.KEY, new JsonPrimitive(updated));
    }

    private void putValue(String key, int value) throws PetwalkException {
        PetwalkWebSocket ws = webSocket;
        if (ws == null) {
            throw new PetwalkException("This setting requires the local WebSocket (enable 'useWebSocket')");
        }
        if (!ws.isConnected()) {
            ws.connect();
        }
        logger.debug("Setting {}={} on door {}", key, value, getThing().getUID());
        ws.put(key, new JsonPrimitive(value));
    }

    private PetwalkLocalApi requireLocalApi() throws PetwalkException {
        PetwalkLocalApi api = localApi;
        if (api == null) {
            throw new PetwalkException("No host configured - the door can only be controlled locally");
        }
        return api;
    }

    // ---- pets and cloud events ----

    public void setPetDiscovery(@Nullable PetwalkPetDiscoveryService discovery) {
        this.petDiscovery = discovery;
    }

    public Collection<PetInfo> getPets() {
        return List.copyOf(pets.values());
    }

    private void updatePets(List<PetInfo> list) {
        for (PetInfo pet : list) {
            PetInfo previous = pets.put(pet.id(), pet);
            if (!pet.equals(previous)) {
                PetwalkPetHandler handler = findPetHandler(pet.id());
                if (handler != null) {
                    handler.applyPetInfo(pet);
                }
                PetwalkPetDiscoveryService discovery = petDiscovery;
                if (discovery != null && !pet.deleted()) {
                    discovery.petDiscovered(pet);
                }
            }
        }
    }

    /**
     * Called by a pet handler after initialization to receive the current pet data.
     */
    public void petHandlerInitialized(PetwalkPetHandler handler) {
        String petId = handler.getPetId();
        PetInfo pet = pets.get(petId);
        if (pet != null) {
            handler.applyPetInfo(pet);
        }
        DoorEvent passage = lastPassagePerPet.get(petId);
        if (passage != null) {
            handler.applyPassage(passage, false);
        }
    }

    private @Nullable PetwalkPetHandler findPetHandler(String petId) {
        for (Thing thing : getThing().getThings()) {
            if (thing.getHandler() instanceof PetwalkPetHandler handler && petId.equals(handler.getPetId())) {
                return handler;
            }
        }
        return null;
    }

    /**
     * Processes new timeline events from the cloud.
     *
     * @param events new events
     * @param history true for the initial load after start-up; no trigger channels are fired then
     */
    private void handleCloudEvents(List<DoorEvent> events, boolean history) {
        List<DoorEvent> sorted = new ArrayList<>(events);
        sorted.sort(Comparator.comparingLong(DoorEvent::id));
        DoorEvent latestPassage = null;
        for (DoorEvent event : sorted) {
            if (!event.isPassage()) {
                continue;
            }
            latestPassage = event;
            String petId = event.petIdOrUnknown();
            lastPassagePerPet.put(petId, event);

            String petName = event.petName();
            String eventPetId = event.petId();
            if (eventPetId != null && petName != null && !pets.containsKey(eventPetId)) {
                updatePets(List.of(new PetInfo(eventPetId, petName, event.species(), false).withRfidIndex(event.rfidIndex())));
            }
            PetwalkPetHandler handler = findPetHandler(petId);
            if (handler != null) {
                handler.applyPassage(event, !history);
            }
            String direction = event.direction();
            if (!history && direction != null) {
                triggerChannel(channel(GROUP_EVENTS, CHANNEL_PASSAGE), direction);
            }
        }
        if (!sorted.isEmpty()) {
            DoorEvent latest = sorted.get(sorted.size() - 1);
            updateState(channel(GROUP_EVENTS, CHANNEL_LAST_EVENT), new StringType(latest.type()));
            updateState(channel(GROUP_EVENTS, CHANNEL_LAST_EVENT_TIME), new DateTimeType(latest.date()));
        }
        if (latestPassage != null) {
            String name = latestPassage.petName();
            updateState(channel(GROUP_EVENTS, CHANNEL_LAST_PET), new StringType(name == null ? "unknown" : name));
            String direction = latestPassage.direction();
            updateState(channel(GROUP_EVENTS, CHANNEL_LAST_DIRECTION),
                    direction == null ? UnDefType.UNDEF : new StringType(direction));
        }
    }

    private void applyUpdateState(UpdateState state) {
        updateState(channel(GROUP_STATUS, CHANNEL_UPDATE_AVAILABLE), OnOffType.from(state.isUpdateAvailable()));
        updateState(channel(GROUP_STATUS, CHANNEL_TARGET_FIRMWARE),
                state.targetVersion().isBlank() ? UnDefType.UNDEF : new StringType(state.targetVersion()));
    }

    /**
     * @return device name reported by the door (pw_clb_v2_...), which is also its name in the cloud, or null
     */
    private @Nullable String getThingName() {
        return getThing().getProperties().get(PROPERTY_THING_NAME);
    }

    // ---- helpers ----

    private ChannelUID channel(String group, String id) {
        return new ChannelUID(getThing().getUID(), group, id);
    }

    private static State onOff(@Nullable Boolean value) {
        return value == null ? UnDefType.UNDEF : OnOffType.from(value);
    }

    private static State string(JsonElement value) {
        String text = PetwalkJson.asString(value);
        return text == null ? UnDefType.UNDEF : new StringType(text);
    }

    private static State number(JsonElement value) {
        Long number = PetwalkJson.asLong(value);
        return number == null ? UnDefType.UNDEF : new DecimalType(number);
    }

    static boolean toBoolean(Command command) {
        if (command instanceof OnOffType onOff) {
            return onOff == OnOffType.ON;
        }
        if (command instanceof OpenClosedType openClosed) {
            return openClosed == OpenClosedType.OPEN;
        }
        if (command instanceof UpDownType upDown) {
            return upDown == UpDownType.UP;
        }
        if (command instanceof DecimalType decimal) {
            return decimal.intValue() != 0;
        }
        Boolean value = PetwalkJson.asBoolean(new JsonPrimitive(command.toFullString()));
        if (value == null) {
            throw new IllegalArgumentException("Cannot interpret '" + command + "' as on/off");
        }
        return value;
    }

    static int toInt(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            return quantity.intValue();
        }
        if (command instanceof DecimalType decimal) {
            return decimal.intValue();
        }
        if (command instanceof OnOffType onOff) {
            return onOff == OnOffType.ON ? 100 : 0;
        }
        try {
            return (int) Math.round(Double.parseDouble(command.toFullString().trim()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Cannot interpret '" + command + "' as number", e);
        }
    }

    static int toSeconds(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> seconds = quantity.toUnit(Units.SECOND);
            if (seconds == null) {
                throw new IllegalArgumentException("Cannot convert '" + command + "' to seconds");
            }
            return seconds.intValue();
        }
        return toInt(command);
    }

    static int toMinutes(Command command) {
        if (command instanceof DateTimeType dateTime) {
            var time = dateTime.getZonedDateTime(java.time.ZoneId.systemDefault());
            return time.getHour() * 60 + time.getMinute();
        }
        return PetwalkJson.timeToMinutes(command.toFullString());
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
