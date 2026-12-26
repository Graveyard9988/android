package org.telegram.tgnet
object TLRPC {
 class Bold:MessageEntity()
 class Link(val url:String):MessageEntity()
 open class MessageEntity { var offset=0;var length=0; companion object { fun TLdeserialize()=MessageEntity() } }
 class TL_messageEntityPre:MessageEntity()
 class TL_messageEntityCode:MessageEntity()
 class TL_messageEntityCustomEmoji:MessageEntity(){ var document:Any?=null }
 class TL_textWithEntities {var text="";var entities=ArrayList<MessageEntity>()}
}

