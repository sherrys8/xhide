package com.tencent.mm.protocal.protobuf;

import java.util.LinkedList;

/**
 * CompileOnly shape of the SNS post protobuf. Only the members the moments filter touches are
 * declared; the real class comes from the host at runtime. The real class carries these as public
 * generated fields (device-verified on 8.0.76 via WcS's identical stub), and toByteArray() is what
 * the clone round trip serializes through.
 */
public class SnsObject {

    /** wxid of the post's author. A real, unobfuscated protobuf field name. */
    public String Username;

    public LinkedList<Object> LikeUserList = new LinkedList<>();
    public int LikeUserListCount;
    public int LikeCount;
    public int LikeFlag;

    public LinkedList<Object> CommentUserList = new LinkedList<>();
    public int CommentUserListCount;
    public int CommentCount;

    public byte[] toByteArray() {
        throw new RuntimeException("Stub!");
    }
}
