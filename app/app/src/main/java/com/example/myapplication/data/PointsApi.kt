package com.example.myapplication.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 积分下载项（由服务端 /api/points/config 下发）。 */
data class PointsItem(
    val id: String,
    val name: String,
    val description: String,
    val cost: Int
)

data class PointsUser(
    val id: String,
    val username: String,
    val points: Int,
    val streak: Int,
    val lastSignInDate: String
)

data class PointsLog(
    val delta: Int,
    val reason: String,
    val createdAt: String
)

/** 可兑换的卡密商品（带库存数量）。 */
data class PointsCardItem(
    val id: String,
    val name: String,
    val description: String,
    val cost: Int,
    val stock: Int
)

/** 用户已兑换得到的卡密记录。 */
data class PointsCardRecord(
    val id: Int,
    val code: String,
    val itemId: String,
    val itemName: String,
    val cost: Int,
    val createdAt: String
)

data class PointsCardRedeem(
    val ok: Boolean,
    val error: String? = null,
    val code: String? = null,
    val itemId: String? = null,
    val itemName: String? = null,
    val cost: Int = 0,
    val points: Int = 0,
    val message: String? = null
)

data class PointsMe(
    val ok: Boolean,
    val error: String? = null,
    val user: PointsUser? = null,
    val todaySigned: Boolean = false,
    val items: List<PointsItem> = emptyList(),
    val logs: List<PointsLog> = emptyList(),
    val dailyReward: Int = 0,
    val cardItems: List<PointsCardItem> = emptyList(),
    val cardHistory: List<PointsCardRecord> = emptyList()
)

data class PointsAuthResult(
    val ok: Boolean,
    val error: String? = null,
    val token: String? = null,
    val username: String? = null
)

data class PointsAction(
    val ok: Boolean,
    val error: String? = null,
    val message: String? = null,
    val points: Int = 0,
    val awarded: Int = 0,
    val already: Boolean = false,
    val streak: Int = 0
)

data class PointsConfig(
    val ok: Boolean,
    val error: String? = null,
    val dailyReward: Int = 0,
    val signupBonus: Int = 0,
    val registrationOpen: Boolean = true,
    val announcement: String = ""
)

data class RemoteDriver(
    val id: String,
    val name: String,
    val description: String,
    val kernelKey: String,
    val version: String,
    val cost: Int,
    val fileName: String,
    val fileSize: Long,
    val createdAt: String
)

data class PointsPurchase(
    val ok: Boolean,
    val error: String? = null,
    val downloadUrl: String? = null,
    val cost: Int = 0,
    val points: Int = 0,
    val message: String? = null
)

private data class PointsHttp(
    val status: Int,
    val json: JSONObject?,
    val transportError: String? = null
)

/**
 * 积分 / 签到 / 卡密 / 下载兑换接口。
 *
 * 服务端是 Cloudflare Worker（R2 网盘），默认地址与内核/驱动同域。
 * 登录态用 Bearer token（来自 login / register 返回的 token）。
 */
object PointsApi {
    const val BASE_URL = "https://wa.915161.xyz"

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        token: String? = null
    ): PointsHttp = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15000
                readTimeout = 30000
                doInput = true
            }
            if (!token.isNullOrBlank()) {
                connection.setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            PointsHttp(status, runCatching { JSONObject(text) }.getOrNull())
        } catch (error: Throwable) {
            PointsHttp(0, null, error.message ?: error.javaClass.simpleName)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun PointsHttp.okJson(): JSONObject? =
        if (status in 200..299) json?.takeIf { it.optBoolean("ok", false) } else null

    private fun PointsHttp.errorText(): String =
        json?.optString("error")?.takeIf { it.isNotBlank() }
            ?: transportError
            ?: "HTTP $status"

    private fun parseUser(json: JSONObject?): PointsUser? {
        val obj = json?.optJSONObject("user") ?: return null
        return PointsUser(
            id = obj.optString("id"),
            username = obj.optString("username"),
            points = obj.optInt("points", 0),
            streak = obj.optInt("streak", 0),
            lastSignInDate = obj.optString("lastSignInDate")
        )
    }

    private fun parseItems(array: org.json.JSONArray?): List<PointsItem> {
        if (array == null) return emptyList()
        val list = mutableListOf<PointsItem>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            list += PointsItem(
                id = obj.optString("id"),
                name = obj.optString("name"),
                description = obj.optString("description"),
                cost = obj.optInt("cost", 0)
            )
        }
        return list
    }

    private fun parseLogs(array: org.json.JSONArray?): List<PointsLog> {
        if (array == null) return emptyList()
        val list = mutableListOf<PointsLog>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            list += PointsLog(
                delta = obj.optInt("delta", 0),
                reason = obj.optString("reason"),
                createdAt = obj.optString("createdAt")
            )
        }
        return list
    }

    private fun parseCardItems(array: org.json.JSONArray?): List<PointsCardItem> {
        if (array == null) return emptyList()
        val list = mutableListOf<PointsCardItem>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            list += PointsCardItem(
                id = obj.optString("id"),
                name = obj.optString("name"),
                description = obj.optString("description"),
                cost = obj.optInt("cost", 0),
                stock = obj.optInt("stock", 0)
            )
        }
        return list
    }

    private fun parseCardHistory(array: org.json.JSONArray?): List<PointsCardRecord> {
        if (array == null) return emptyList()
        val list = mutableListOf<PointsCardRecord>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            list += PointsCardRecord(
                id = obj.optInt("id", 0),
                code = obj.optString("code"),
                itemId = obj.optString("itemId"),
                itemName = obj.optString("itemName"),
                cost = obj.optInt("cost", 0),
                createdAt = obj.optString("createdAt")
            )
        }
        return list
    }

    suspend fun register(username: String, password: String): PointsAuthResult {
        val body = JSONObject().put("username", username).put("password", password)
        val res = request("POST", "/api/points/register", body)
        val json = res.okJson() ?: return PointsAuthResult(false, res.errorText())
        return PointsAuthResult(true, token = json.optString("token"), username = parseUser(json)?.username)
    }

    suspend fun login(username: String, password: String): PointsAuthResult {
        val body = JSONObject().put("username", username).put("password", password)
        val res = request("POST", "/api/points/login", body)
        val json = res.okJson() ?: return PointsAuthResult(false, res.errorText())
        return PointsAuthResult(true, token = json.optString("token"), username = parseUser(json)?.username)
    }

    suspend fun logout(token: String) {
        request("POST", "/api/points/logout", null, token)
    }

    suspend fun me(token: String): PointsMe {
        val res = request("GET", "/api/points/me", null, token)
        val json = res.okJson() ?: return PointsMe(false, res.errorText())
        return PointsMe(
            ok = true,
            user = parseUser(json),
            todaySigned = json.optBoolean("todaySigned", false),
            items = parseItems(json.optJSONArray("items")),
            logs = parseLogs(json.optJSONArray("logs")),
            dailyReward = json.optInt("dailyReward", 0),
            cardItems = parseCardItems(json.optJSONArray("cardItems")),
            cardHistory = parseCardHistory(json.optJSONArray("cardHistory"))
        )
    }

    suspend fun signIn(token: String): PointsAction {
        val res = request("POST", "/api/points/sign-in", JSONObject(), token)
        val json = res.okJson() ?: return PointsAction(false, error = res.errorText())
        return PointsAction(
            ok = true,
            message = json.optString("message"),
            points = json.optInt("points", 0),
            awarded = json.optInt("awarded", 0),
            already = json.optBoolean("already", false),
            streak = json.optInt("streak", 0)
        )
    }

    suspend fun redeem(token: String, code: String): PointsAction {
        val body = JSONObject().put("code", code)
        val res = request("POST", "/api/points/redeem", body, token)
        val json = res.okJson() ?: return PointsAction(false, error = res.errorText())
        return PointsAction(
            ok = true,
            message = json.optString("message"),
            points = json.optInt("points", 0),
            awarded = json.optInt("value", 0)
        )
    }

    suspend fun purchase(token: String, itemId: String): PointsPurchase {
        val body = JSONObject().put("itemId", itemId)
        val res = request("POST", "/api/points/purchase", body, token)
        val json = res.okJson()
            ?: return PointsPurchase(false, error = res.errorText(), points = res.json?.optInt("points", 0) ?: 0)
        return PointsPurchase(
            ok = true,
            downloadUrl = json.optString("downloadUrl"),
            cost = json.optInt("cost", 0),
            points = json.optInt("points", 0),
            message = json.optString("message")
        )
    }
    suspend fun redeemCard(token: String, itemId: String): PointsCardRedeem {
        val body = JSONObject().put("itemId", itemId)
        val res = request("POST", "/api/points/cards/redeem", body, token)
        val json = res.okJson() ?: return PointsCardRedeem(false, error = res.errorText())
        return PointsCardRedeem(
            ok = true,
            code = json.optString("code"),
            itemId = json.optString("itemId"),
            itemName = json.optString("itemName"),
            cost = json.optInt("cost", 0),
            points = json.optInt("points", 0),
            message = json.optString("message")
        )
    }

    suspend fun cardHistory(token: String): List<PointsCardRecord> {
        val res = request("GET", "/api/points/cards/history", null, token)
        if (res.okJson() == null) return emptyList()
        return parseCardHistory(res.json?.optJSONArray("history"))
    }

    suspend fun config(): PointsConfig {
        val res = request("GET", "/api/points/config")
        val json = res.okJson() ?: return PointsConfig(false, res.errorText())
        return PointsConfig(
            ok = true,
            dailyReward = json.optInt("dailyReward", 0),
            signupBonus = json.optInt("signupBonus", 0),
            registrationOpen = json.optBoolean("registrationOpen", true),
            announcement = json.optString("announcement")
        )
    }

    suspend fun drivers(): List<RemoteDriver> {
        val res = request("GET", "/api/points/drivers")
        val json = res.okJson() ?: return emptyList()
        val arr = json.optJSONArray("drivers") ?: return emptyList()
        val list = mutableListOf<RemoteDriver>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list += RemoteDriver(
                id = o.optString("id"),
                name = o.optString("name"),
                description = o.optString("description"),
                kernelKey = o.optString("kernelKey"),
                version = o.optString("version"),
                cost = o.optInt("cost", 0),
                fileName = o.optString("fileName"),
                fileSize = o.optLong("fileSize", 0),
                createdAt = o.optString("createdAt")
            )
        }
        return list
    }

    suspend fun kernels(): List<RemoteDriver> {
        val res = request("GET", "/api/points/kernels")
        val json = res.okJson() ?: return emptyList()
        val arr = json.optJSONArray("kernels") ?: return emptyList()
        val list = mutableListOf<RemoteDriver>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list += RemoteDriver(
                id = o.optString("id"),
                name = o.optString("name"),
                description = o.optString("description"),
                kernelKey = o.optString("kernelKey"),
                version = o.optString("version"),
                cost = o.optInt("cost", 0),
                fileName = o.optString("fileName"),
                fileSize = o.optLong("fileSize", 0),
                createdAt = o.optString("createdAt")
            )
        }
        return list
    }

}
