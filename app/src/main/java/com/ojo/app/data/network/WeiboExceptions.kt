package com.ojo.app.data.network

import java.io.IOException

class WeiboAuthExpiredException(
    message: String = "登录状态已过期，请重新登录",
) : IOException(message)

class WeiboCaptchaRequiredException(
    val captchaUrl: String,
    message: String = "触发微博安全验证，请完成验证后重试",
) : IOException(message)

class WeiboApiException(
    val code: Int,
    override val message: String,
    cause: Throwable? = null,
) : IOException(message, cause)
