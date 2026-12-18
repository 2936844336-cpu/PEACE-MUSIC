package com.peace.nativeapp.data

import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

/**
 * 网易云本地加密核心（1:1 移植自服务端 lib/ncm.js，与 Kasumi 同款 eapi/weapi 算法）。
 * 全部在 App 本地完成，不经过任何自建服务器。
 *  - eapi: AES-128-ECB(key=e82ckenh8dichen8) of
 *          "{path}-36cd479b6b5-{json}-36cd479b6b5-{md5(nobody+path+use+json+md5forencrypt)}"
 *  - weapi: 两次 AES-128-CBC + RSA(modpow) encSecKey，用于登录/验证码通道。
 */
object NeteaseCrypto {
    private const val EAPI_KEY = "e82ckenh8dichen8"
    private const val WEAPI_KEY = "0CoJUm6Qyw8W8jud"
    private const val WEAPI_IV = "0102030405060708"
    private const val WEAPI_PUBKEY = "010001"
    private const val WEAPI_MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417" +
        "629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b" +
        "424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private const val WEAPI_RANDOM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private const val AES_SALT = "36cd479b6b5"

    fun md5(s: String): String {
        val md = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return md.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun aesCbcEncrypt(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(WEAPI_IV.toByteArray(Charsets.UTF_8))
        )
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    /** eapi params（大写 hex） */
    fun eapiParams(path: String, payloadJson: String): String {
        val digest = md5("nobody" + path + "use" + payloadJson + "md5forencrypt")
        val text = "$path-$AES_SALT-$payloadJson-$AES_SALT-$digest"
        val enc = aesEcbEncrypt(text.toByteArray(Charsets.UTF_8), EAPI_KEY.toByteArray(Charsets.UTF_8))
        return enc.joinToString("") { "%02X".format(it.toInt() and 0xff) }
    }

    /** weapi 加密：返回 params / encSecKey */
    fun weapiEncrypt(obj: String): Pair<String, String> {
        val secret = buildString {
            repeat(16) { append(WEAPI_RANDOM[java.util.Random().nextInt(WEAPI_RANDOM.length)]) }
        }
        val p1 = aesCbcEncrypt(obj, WEAPI_KEY)
        val params = aesCbcEncrypt(p1, secret)
        val rev = secret.reversed()
        val b = BigInteger(rev.toByteArray(Charsets.UTF_8).toHexString(), 16).mod(BigInteger(WEAPI_MODULUS, 16))
        val e = BigInteger(WEAPI_PUBKEY, 16)
        val m = BigInteger(WEAPI_MODULUS, 16)
        val encSecKey = b.modPow(e, m).toString(16).padStart(256, '0')
        return params to encSecKey
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** 游客 cookie：deviceId + csrf(md5) + NMTID 等固定头 */
    fun baseCookie(): String {
        val deviceId = java.util.UUID.randomUUID().toString().replace("-", "")
        val csrf = md5(deviceId)
        val nmtid = randomHex(16)
        return "deviceId=$deviceId; __csrf=$csrf; NMTID=$nmtid; " +
            "versioncode=1000022; appver=1.0.22; os=magicos; channel=netease"
    }

    fun randomHex(bytes: Int): String {
        val b = ByteArray(bytes)
        java.util.Random().nextBytes(b)
        return b.toHexString()
    }
}
