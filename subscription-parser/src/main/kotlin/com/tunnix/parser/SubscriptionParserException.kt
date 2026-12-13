package com.tunnix.parser

sealed class SubscriptionParserException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidDomainException(domain: String?) :
        SubscriptionParserException("دامنه '$domain' غیرمجاز است. / Domain '$domain' is not allowed.")

    class NetworkException(rawMessage: String, cause: Throwable? = null) :
        SubscriptionParserException(
            if (rawMessage.contains(" / ")) {
                val parts = rawMessage.split(" / ", limit = 2)
                "خطا در برقراری ارتباط با سرور سابسکریپشن: ${parts[0]} / Network error: ${parts.getOrElse(1) { parts[0] }}"
            } else {
                "خطا در برقراری ارتباط با سرور سابسکریپشن: $rawMessage / Network error: $rawMessage"
            },
            cause
        )

    class ServerMessageException(message: String) :
        SubscriptionParserException(message)

    class EmptySubscriptionException :
        SubscriptionParserException("سابسکریپشن خالی است یا سروری یافت نشد. / Subscription is empty or contains no valid servers.")

    class UnsupportedFormatException(message: String) :
        SubscriptionParserException("فرمت لینک یا محتوا نامعتبر است: $message / Invalid format: $message")
}
