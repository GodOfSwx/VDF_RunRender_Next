package dev.archetype.vfx.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Lossless compressed keyframes and byte deltas. Used only at checkpoint/seek boundaries. */
final class CheckpointArchive {
    private static final int MAX_BYTES=256*1024*1024;
    static final class Packet {
        final Packet base;
        final byte[] payload;
        final int length,depth;
        final long checksum;
        Packet(Packet base,byte[] payload,int length,long checksum) {
            this.base=base;this.payload=payload;this.length=length;
            this.checksum=checksum;this.depth=base==null?0:base.depth+1;
        }
    }
    static Packet pack(String json,Packet previous) {
        byte[] bytes=json.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>MAX_BYTES)throw new IllegalArgumentException("Checkpoint archive exceeds size limit");
        byte[] payload=compress(bytes);
        Packet base=null;
        if(previous!=null&&previous.depth<7) {
            byte[] old=unpackBytes(previous),delta=bytes.clone();
            for(int i=0;i<Math.min(delta.length,old.length);i++)delta[i]^=old[i];
            byte[] packedDelta=compress(delta);
            if(packedDelta.length<payload.length){payload=packedDelta;base=previous;}
        }
        var checksum=new CRC32();checksum.update(bytes);
        return new Packet(base,payload,bytes.length,checksum.getValue());
    }
    /** Removes a pruned dependency without changing any descendant's reconstructed bytes. */
    static Packet detach(Packet packet,Packet removed,IdentityHashMap<Packet,Packet> replacements) {
        Packet cached=replacements.get(packet);
        if(cached!=null)return cached;
        Packet replacement=packet;
        if(packet.base==removed)
            replacement=new Packet(null,compress(unpackBytes(packet)),packet.length,packet.checksum);
        else if(packet.base!=null) {
            Packet base=detach(packet.base,removed,replacements);
            if(base!=packet.base)replacement=new Packet(base,packet.payload,packet.length,packet.checksum);
        }
        replacements.put(packet,replacement);
        return replacement;
    }

    static String unpack(Packet packet) { return new String(unpackBytes(packet),StandardCharsets.UTF_8); }
    private static byte[] unpackBytes(Packet packet) {
        if(packet.length<0||packet.length>MAX_BYTES||packet.depth>7)
            throw new IllegalArgumentException("Invalid checkpoint archive size/depth");
        byte[] bytes=new byte[packet.length];
        var inflater=new Inflater();
        try {
            inflater.setInput(packet.payload);int offset=0;
            while(offset<bytes.length) {
                int count=inflater.inflate(bytes,offset,bytes.length-offset);
                if(count==0)break;
                offset+=count;
            }
            if(offset!=bytes.length||!inflater.finished()||inflater.getRemaining()!=0)
                throw new IllegalArgumentException("Truncated checkpoint archive");
        } catch(DataFormatException ex) {
            throw new IllegalArgumentException("Invalid checkpoint archive",ex);
        } finally { inflater.end(); }
        if(packet.base!=null) {
            byte[] base=unpackBytes(packet.base);
            for(int i=0;i<Math.min(bytes.length,base.length);i++)bytes[i]^=base[i];
        }
        var checksum=new CRC32();checksum.update(bytes);
        if(checksum.getValue()!=packet.checksum)throw new IllegalArgumentException("Checkpoint archive checksum mismatch");
        return bytes;
    }
    private static byte[] compress(byte[] bytes) {
        var deflater=new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(bytes);deflater.finish();
            var out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];
            while(!deflater.finished())out.write(buffer,0,deflater.deflate(buffer));
            return out.toByteArray();
        } finally { deflater.end(); }
    }
}
