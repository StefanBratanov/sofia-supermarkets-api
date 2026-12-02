package com.stefanbratanov.sofiasupermarketsapi.interfaces

interface CdnUploader {

  fun findExisting(key: String): String?

  fun upload(key: String, url: String): String
}
