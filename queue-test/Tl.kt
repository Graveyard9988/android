package org.telegram.tgnet
object TLRPC {
 open class MessageEntity { var offset=0;var length=0; companion object { fun TLdeserialize()=MessageEntity() } }
 class TL_messageEntityPre:MessageEntity()
 class TL_messageEntityCode:MessageEntity()
 class TL_messageEntityCustomEmoji:MessageEntity(){ var document:Any?=null }
 class TL_textWithEntities {var text="";var entities=ArrayList<MessageEntity>()}
}
