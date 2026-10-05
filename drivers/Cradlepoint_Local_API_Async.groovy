/*
 * Cradlepoint Local API (HTTP) — Hubitat Driver (ASYNC)
 * Polls AER2200 via local REST API (/api/...) and updates attributes.
 * Focus: GPS, Cellular signal, PoE/Ethernet status, client counts.
 *
 * Author: Anthony Uwadia (async refactor)
 * License: Apache 2.0
 */

import groovy.json.JsonSlurper
import groovy.json.JsonBuilder
import groovy.transform.Field

metadata {
  definition(name: "Cradlepoint Local API (HTTP) [ASYNC]", namespace: "elitexen", author: "Anthony Uwadia") {
    capability "Initialize"
    capability "Configuration"
    capability "Refresh"
    capability "Sensor"
    capability "Battery"
    capability "VoltageMeasurement"
    capability "TemperatureMeasurement"
    capability "SignalStrength"

    command "setPoe", [[name:"port*", type:"NUMBER", description:"1-4"], [name:"enabled*", type:"BOOL"]]
    command "UpdateHub"
    command "UpdateHubWithUrl", [[name:"hubUrl", type:"STRING"]]

    attribute "LastUpdated", "string"

    attribute "Latitude", "number"
    attribute "Longitude", "number"
    attribute "GPS", "string"
    attribute "gpsAltitudeM", "number"
    attribute "gpsSpeedKnots", "number"
    attribute "gpsHeading", "number"
    attribute "gpsSats", "number"
    attribute "gpsAgeSec", "number"

    attribute "wanPrimary", "string"
    attribute "wanConnectionState", "string"
    attribute "wanPublicIp", "string"
    attribute "wanGateway", "string"
    attribute "wanDns1", "string"
    attribute "wanDns2", "string"
    attribute "cellConnState", "string"
    attribute "cellIp", "string"
    attribute "dbm", "string"
    attribute "rsrp", "string"
    attribute "rsrq", "string"
    attribute "sinr", "string"
    attribute "signalScore", "string"
    attribute "cellCarrier", "string"
    attribute "rfBand", "string"
    attribute "rfChannel", "string"
    attribute "plmn", "string"
    attribute "roaming", "string"
    attribute "wanInBps", "number"
    attribute "wanOutBps", "number"
    attribute "wanInBytes", "number"
    attribute "wanOutBytes", "number"

    attribute "poeBudgetW", "number"
    (1..4).each { n ->
      attribute "port${n}_name", "string"
      attribute "port${n}_link", "string"
      attribute "port${n}_speed", "string"
      attribute "poe${n}_enabled", "bool"
      attribute "poe${n}_power", "string"
      attribute "poe${n}_detect", "string"
      attribute "poe${n}_class", "string"
      attribute "poe${n}_current_mA", "number"
      attribute "poe${n}_voltage_V", "number"
      attribute "poe${n}_watts", "number"
    }

    attribute "clientsDhcpLeases", "number"
    attribute "clientsActive", "number"
    attribute "clientsTotalSeen", "number"
    attribute "clientsByNetwork", "string"
    attribute "topTalker", "string"

    attribute "systemUptimeSec", "number"
    attribute "systemTime", "number"
  }

  preferences {
    input name:"routerHost", type:"text", title:"Router host/IP", required:true, defaultValue:"10.10.10.1"
    input name:"routerPort", type:"number", title:"Router port", required:true, defaultValue:80
    input name:"useHttps",   type:"bool",   title:"Use HTTPS (self-signed ok if LAN only)", defaultValue:false
    input name:"ignoreSSLIssues", type:"bool", title:"Ignore SSL issues (self-signed)", defaultValue:true

    input name:"routerUser", type:"text",   title:"Router username", required:true
    input name:"routerPass", type:"password", title:"Router password", required:true

    input name:"pollSeconds", type:"number", title:"Polling interval (sec)", defaultValue:30, range:"5..3600"
    input name:"configRefreshSec", type:"number", title:"Refresh /api/config/ethernet every (sec)", defaultValue:600, range:"60..86400"
    input name:"modemIdsCsv", type:"text", title:"Optional: modem IDs (comma-separated) for signal/IP", required:false

    input name:"ApiKey", type:"text", title:"Optional: Google Maps API key (ZIP/TZ resolution)", required:false

    input name:"logEnable", type:"bool", title:"Enable debug logging", defaultValue:true
  }
}

@Field final BigDecimal MAX_VOLTAGE = 11.7G
@Field final BigDecimal MIN_VOLTAGE = 10.3G

def installed() { initialize() }
def updated()   { initialize() }
def configure() { initialize() }

def initialize() {
  unschedule()
  state._cfgLastTs = state._cfgLastTs ?: 0L
  if (logEnable) log.debug "Initialized; polling every ${(pollSeconds ?: 30)}s"
  runIn(1, "refresh")
}

private void scheduleNextPoll() {
  Integer s = (pollSeconds as Integer) ?: 30
  runIn(Math.max(5, s), "refresh")
}

def refresh() {
  // kick off async GET /api/status; config refresh decision happens in callback
  def params = httpParams("status")
  if (logEnable) log.debug "HTTP GET ${params.uri}"
  try {
    asynchttpGet("cbStatus", params, [ts: now()])
  } catch (e) {
    log.warn "asynchttpGet(status) error: ${e}"
  } finally {
    scheduleNextPoll()
  }
}

def setPoe(Number port, Boolean enabled) {
  if (!port || port < 1 || port > 4) { log.warn "setPoe: port must be 1..4"; return }
  def params = httpParams("config/ethernet/${port as int}/pse_power_enabled")
  params.requestContentType = "application/x-www-form-urlencoded"
  params.contentType = "text/plain"
  params.body = [ data: toNcosData(enabled ? true : false) ]
  if (logEnable) log.debug "HTTP PUT ${params.uri} data=${params.body}"
  try {
    asynchttpPut("cbPut", params, [port: port as int, enabled: enabled as boolean])
  } catch (e) {
    log.warn "asynchttpPut error: ${e}"
  }
}

def UpdateHub() { updateHubLocation(null) }
def UpdateHubWithUrl(String url) { updateHubLocation(url) }

// ===== Async callbacks =====

void cbStatus(resp, data) {
  try {
    if (resp?.status != 200) { log.warn "GET /status -> ${resp?.status}"; return }
    Map statusData = parseResp(resp)
    if (!statusData || statusData.isEmpty()) { log.warn "status payload empty"; return }

    // Decide whether to refresh /api/config/ethernet
    Long nowMs = now()
    Integer cfgInt = (configRefreshSec as Integer) ?: 600
    boolean needCfg = (nowMs - ((state._cfgLastTs ?: 0L) as Long)) > (cfgInt * 1000L)

    if (needCfg) {
      def p = httpParams("config/ethernet")
      if (logEnable) log.debug "HTTP GET ${p.uri}"
      asynchttpGet("cbConfig", p, [status: statusData])
      state._cfgLastTs = nowMs
    } else {
      processAll(statusData, [:])
    }
  } catch (e) {
    log.warn "cbStatus error: ${e}"
  }
}

void cbConfig(resp, data) {
  try {
    if (resp?.status != 200) { log.warn "GET /config/ethernet -> ${resp?.status}"; processAll(data.status as Map, [:]); return }
    Map cfg = parseResp(resp)
    processAll(data.status as Map, cfg ?: [:])
  } catch (e) {
    log.warn "cbConfig error: ${e}"
  }
}

void cbPut(resp, data) {
  try {
    if (resp?.status == 200) {
      def m = parseResp(resp)
      if (m?.success == true && logEnable) log.debug "PoE port ${data.port} set to ${data.enabled}"
      // verify by refreshing quickly
      runIn(1, "refresh")
    } else {
      log.warn "PUT result -> ${resp?.status}"
    }
  } catch (e) {
    log.warn "cbPut error: ${e}"
  }
}

// ===== Parse & update =====

private void processAll(Map statusData, Map configData) {
  updateSystem(statusData)
  updateGps(statusData)
  updateCellular(statusData)
  updateEthernet(statusData, configData)
  updateClientCounts(statusData)

  // Voltage / Battery (if ADC present)
  def adcV = statusData?.system?.adc?.channel?.get("1")?.voltage
  if (adcV != null) {
    BigDecimal v = (adcV as BigDecimal).setScale(2, BigDecimal.ROUND_HALF_UP)
    sendEvent(name:"voltage", value: v)
    sendEvent(name:"voltageStr", value: "${v}V")
    sendEvent(name:"battery", value: estimateBatteryPct(v))
  }

  // Success timestamp (state + attribute)
  def ts = new Date().format('yyyy-MM-dd HH:mm:ss', location?.timeZone ?: TimeZone.getTimeZone('UTC'))
  state.LastUpdated = ts
  sendEvent(name:"LastUpdated", value: ts)
}

private void updateSystem(Map statusData) {
  def sys = statusData?.system ?: [:]
  if (sys.temperature != null) sendEvent(name:"temperature", value: sys.temperature as BigDecimal)
  if (sys.uptime != null)     sendEvent(name:"systemUptimeSec", value: (sys.uptime as BigDecimal))
  if (sys.time != null)       sendEvent(name:"systemTime", value: (sys.time as BigDecimal))
  if (sys.wan_signal_strength != null) sendEvent(name:"lqi", value: (sys.wan_signal_strength as Integer))
}

private void updateGps(Map statusData) {
  def fx = statusData?.gps?.fix ?: [:]
  if (!fx) return
  if (fx.altitude_meters != null)   sendEvent(name:"gpsAltitudeM", value: fx.altitude_meters)
  if (fx.ground_speed_knots != null)sendEvent(name:"gpsSpeedKnots", value: fx.ground_speed_knots)
  if (fx.heading != null)           sendEvent(name:"gpsHeading", value: fx.heading)
  if (fx.satellites != null)        sendEvent(name:"gpsSats", value: fx.satellites)
  if (fx.age != null)               sendEvent(name:"gpsAgeSec", value: fx.age)

  def lat = toDecimal(fx?.latitude?.degree, fx?.latitude?.minute, fx?.latitude?.second)
  def lon = toDecimal(fx?.longitude?.degree, fx?.longitude?.minute, fx?.longitude?.second)
  if (lat != null) sendEvent(name:"Latitude", value: lat)
  if (lon != null) sendEvent(name:"Longitude", value: lon)
  if (lat != null && lon != null) sendEvent(name:"GPS", value: "${lat},${lon}")
}

private void updateCellular(Map statusData) {
  def wan = statusData?.wan ?: [:]
  sendEvent(name:"wanConnectionState", value: wan.connection_state ?: "-")
  sendEvent(name:"wanPrimary", value: wan.primary_device ?: "-")

  def ipi = wan?.ipinfo
  if (ipi) {
    if (ipi.ip_address) sendEvent(name:"wanPublicIp", value: ipi.ip_address)
    if (ipi.gateway)    sendEvent(name:"wanGateway", value: ipi.gateway)
    def dns = (ipi.dns instanceof List) ? ipi.dns : []
    if (dns) sendEvent(name:"wanDns1", value: dns[0])
    if (dns?.size() > 1) sendEvent(name:"wanDns2", value: dns[1])
  }

  String primary = wan?.primary_device as String
  String mdmId = primary?.startsWith("mdm-") ? primary :
                 (wan?.devices?.keySet()?.find { it?.startsWith("mdm-") } as String)
  def dev = wan?.devices?."${mdmId}"
  if (!dev) return

  def st = dev?.status ?: [:]
  def dx = dev?.diagnostics ?: [:]

  if (st.connection_state) sendEvent(name:"cellConnState", value: st.connection_state)
  if (st?.ipinfo?.ip_address) sendEvent(name:"cellIp", value: st.ipinfo.ip_address)

  if (dx.DBM     != null) sendEvent(name:"dbm",  value: dx.DBM as String)
  if (dx.RSRP    != null) sendEvent(name:"rsrp", value: dx.RSRP as String)
  if (dx.RSRQ    != null) sendEvent(name:"rsrq", value: dx.RSRQ as String)
  if (dx.SINR    != null) sendEvent(name:"sinr", value: dx.SINR as String)
  if (dx.SS      != null) sendEvent(name:"signalScore", value: dx.SS as String)
  if (dx.CARRID  != null) sendEvent(name:"cellCarrier", value: dx.CARRID as String)
  if (dx.RFBAND  != null) sendEvent(name:"rfBand", value: dx.RFBAND as String)
  if (dx.RFCHANNEL!= null) sendEvent(name:"rfChannel", value: dx.RFCHANNEL as String)
  if (dx.CUR_PLMN!= null) sendEvent(name:"plmn", value: dx.CUR_PLMN as String)
  if (dx.ROAM    != null) sendEvent(name:"roaming", value: dx.ROAM as String)

  def stt = wan?.stats ?: [:]
  if (stt.ibps   != null) sendEvent(name:"wanInBps",   value: (stt.ibps as Long))
  if (stt.obps   != null) sendEvent(name:"wanOutBps",  value: (stt.obps as Long))
  if (stt."in"   != null) sendEvent(name:"wanInBytes", value: (stt."in" as Long))
  if (stt."out"  != null) sendEvent(name:"wanOutBytes", value: (stt."out" as Long))
}

private void updateEthernet(Map statusData, Map configData) {
  def ports = (statusData?.ethernet instanceof List) ? statusData.ethernet : []
  ports.each { p ->
    Integer n = (p.port as Integer)
    if (n == null || n < 1 || n > 4) return
    if (p.link != null)       sendEvent(name:"port${n}_link",  value: p.link)
    if (p.link_speed != null) sendEvent(name:"port${n}_speed", value: p.link_speed)

    if (p.containsKey('poe_power'))   sendEvent(name:"poe${n}_power",       value: p.poe_power)
    if (p.containsKey('poe_detect'))  sendEvent(name:"poe${n}_detect",      value: p.poe_detect)
    if (p.containsKey('poe_class'))   sendEvent(name:"poe${n}_class",       value: p.poe_class)
    if (p.containsKey('poe_current')) sendEvent(name:"poe${n}_current_mA",  value: (p.poe_current as BigDecimal))
    if (p.containsKey('poe_voltage')) sendEvent(name:"poe${n}_voltage_V",   value: (p.poe_voltage as BigDecimal))
    if (p.poe_current != null && p.poe_voltage != null) {
      BigDecimal watts = ((p.poe_current as BigDecimal) * (p.poe_voltage as BigDecimal)) / 1000G
      sendEvent(name:"poe${n}_watts", value: watts.setScale(2, BigDecimal.ROUND_HALF_UP))
    }
  }

  def budget = statusData?.system?.poe_pse?.power_budget
  if (budget != null) sendEvent(name:"poeBudgetW", value: budget)

  def cfgPorts = (configData?.ethernet instanceof List) ? configData.ethernet : []
  cfgPorts.each { c ->
    Integer n = (c.port as Integer)
    if (n == null || n < 1 || n > 4) return
    if (c.port_name) sendEvent(name:"port${n}_name", value: c.port_name)
    if (c.containsKey('pse_power_enabled')) sendEvent(name:"poe${n}_enabled", value: (c.pse_power_enabled as Boolean))
  }
}

private void updateClientCounts(Map statusData) {
  try {
    def leases = (statusData?.dhcpd?.leases instanceof List) ? statusData.dhcpd.leases : []
    sendEvent(name:"clientsDhcpLeases", value: leases.size())

    def stats = (statusData?.client_usage?.stats instanceof List) ? statusData.client_usage.stats : []
    long nowSec = (now()/1000L) as long
    int activeWindowSec = 300
    int active = stats.count { it?.last_time && (nowSec - (it.last_time as long)) <= activeWindowSec }
    sendEvent(name:"clientsActive", value: active)
    sendEvent(name:"clientsTotalSeen", value: stats.size())

    def byNet = [:].withDefault { 0 }
    stats.each { s -> byNet[(s?.network ?: "*")] = (byNet[(s?.network ?: "*")] + 1) }
    sendEvent(name:"clientsByNetwork", value: new JsonBuilder(byNet).toString())

    def top = stats.max { ((it?.up_delta ?: 0L) as long) + ((it?.down_delta ?: 0L) as long) }
    if (top) {
      long bytes = ((top?.up_delta ?: 0L) as long) + ((top?.down_delta ?: 0L) as long)
      sendEvent(name:"topTalker", value: "${top?.name ?: top?.mac} ${bytes}B")
    }
  } catch (e) {
    if (logEnable) log.debug "updateClientCounts error: $e"
  }
}

// ===== Hub location (optional; retained) =====

def updateHubLocation(String url=null) {
  def newLat = device.currentValue("Latitude")
  def newLon = device.currentValue("Longitude")
  def newZip = device.currentValue("PostCode")
  def newTz  = device.currentValue("Timezone")
  if (!url) url = "127.0.0.1:8080"
  def ip = "http://${url}/location/update"
  def hubId = location.hub.id
  def body = [ id: hubId, name: location.hub.name, version:1, timeZone:newTz, latitude:"${newLat}", longitude:"${newLon}",
               clock: location.getTimeFormat(), zipCode:"${newZip}", temperatureScale: location.temperatureScale, voice:"Matthew", mdnsName: location.hub.name ]
  try {
    // leave this synchronous httpPost; it’s internal to your LAN admin tool
    def resp = httpPost([uri: ip, contentType:"application/json", body: body, timeout:10])
    if (resp?.status==200 && logEnable) log.debug "Hub Location updated"
  } catch (e) { log.warn "updateHubLocation failed: ${e.message}" }
}

// ===== Utils =====

private BigDecimal estimateBatteryPct(BigDecimal v) {
  try {
    if (v >= MAX_VOLTAGE) return 100G
    if (v <= MIN_VOLTAGE) return 0G
    return (((v - MIN_VOLTAGE)/(MAX_VOLTAGE - MIN_VOLTAGE))*100G).setScale(0, BigDecimal.ROUND_HALF_UP)
  } catch (e) { return 0G }
}

private BigDecimal toDecimal(def deg, def min, def sec) {
  if (deg==null || min==null || sec==null) return null
  BigDecimal d = ( (deg.abs() as BigDecimal) + (min as BigDecimal)/60G + (sec as BigDecimal)/3600G ).setScale(6, BigDecimal.ROUND_HALF_UP)
  if ((deg as BigDecimal) < 0G) d = d * -1G
  return d
}

private Map parseResp(resp) {
  // Try resp.getJson(), then resp.data
  try {
    def j = resp?.getJson()
    if (j instanceof Map) {
      return (j?.data instanceof Map) ? (j.data as Map) : (j as Map)
    }
  } catch (ignored) { }
  def raw = resp?.data
  if (raw instanceof Map) return raw as Map
  try { return new JsonSlurper().parseText(raw?.toString() ?: "{}") as Map } catch (e) { return [:] }
}

private String baseUrl() {
  def scheme = useHttps ? "https" : "http"
  return "${scheme}://${routerHost}:${routerPort}/api/"
}

private Map httpParams(String path) {
  return [
    uri: baseUrl() + path,
    headers: [
      "Accept":"application/json",
      "Authorization": basicAuth()
    ],
    timeout: 10,
    ignoreSSLIssues: (ignoreSSLIssues == true)
  ]
}

private static String toNcosData(Object v) {
  if (v instanceof Number || v instanceof Boolean) return v.toString()
  return "\"${v.toString()}\""
}

private String basicAuth() {
  return "Basic " + "${routerUser}:${routerPass}".bytes.encodeBase64().toString()
}

