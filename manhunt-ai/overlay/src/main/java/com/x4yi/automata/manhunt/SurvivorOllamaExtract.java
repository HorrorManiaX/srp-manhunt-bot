package com.x4yi.automata.manhunt;

import io.airlift.compress.zstd.ZstdInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Standalone child JVM: no Minecraft classes or system tar/zstd dependencies. */
public final class SurvivorOllamaExtract {
    private static final long LIMIT=16L*1024*1024*1024;
    private record Link(Path target,Path source,boolean symbolic){}
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IOException("expected archive and destination");
        Path root=Path.of(args[1]).toAbsolutePath().normalize();
        if(!Files.isDirectory(root)||Files.isSymbolicLink(root))throw new IOException("invalid extraction root");
        try(var list=Files.list(root)){if(list.findAny().isPresent())throw new IOException("extraction root is not empty");}
        List<Link> links=new ArrayList<>();long bytes=0;int entries=0;
        try(var input=new TarArchiveInputStream(new ZstdInputStream(new BufferedInputStream(Files.newInputStream(Path.of(args[0])))))){
            TarArchiveEntry e;
            byte[] buf=new byte[128*1024];
            while((e=input.getNextTarEntry())!=null){
                if(++entries>100000||!e.isCheckSumOK())throw new IOException("invalid archive header");
                Path target=safe(root,e.getName());
                if(e.isDirectory()){Files.createDirectories(target);continue;}
                if(target.equals(root))throw new IOException("invalid archive entry");
                Files.createDirectories(target.getParent());
                if(e.isSymbolicLink()||e.isLink()){
                    Path link=Path.of(e.getLinkName());
                    if(link.isAbsolute())throw new IOException("absolute archive link");
                    Path source=(e.isSymbolicLink()?target.getParent():root).resolve(link).normalize();
                    if(!source.startsWith(root)||source.equals(target))throw new IOException("unsafe archive link");
                    links.add(new Link(target,source,e.isSymbolicLink()));continue;
                }
                if(!e.isFile()||e.isSparse())throw new IOException("unsupported archive entry "+e.getName());
                long size=e.getSize();
                if(size<0||size>LIMIT-bytes)throw new IOException("archive expansion limit");
                try(var out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)){
                    long remain=size;
                    while(remain>0){int n=input.read(buf,0,(int)Math.min(buf.length,remain));if(n<0)throw new EOFException(e.getName());out.write(buf,0,n);remain-=n;}
                }
                bytes+=size;
                if((e.getMode()&0111)!=0&&!target.toFile().setExecutable(true,true))throw new IOException("cannot set executable bit");
            }
        }
        // Links are deferred until no further file writes can traverse them.
        for(int pass=0;!links.isEmpty()&&pass<64;pass++){
            boolean changed=false;
            for(var it=links.iterator();it.hasNext();){
                Link link=it.next();
                if(!Files.exists(link.source()))continue;
                if(!link.source().toRealPath().startsWith(root.toRealPath()))throw new IOException("archive link escapes root");
                if(link.symbolic())Files.createSymbolicLink(link.target(),link.target().getParent().relativize(link.source()));
                else Files.createLink(link.target(),link.source());
                it.remove();changed=true;
            }
            if(!changed)break;
        }
        if(!links.isEmpty())throw new IOException("unresolved archive links: "+links.size());
        System.out.println("Extracted "+entries+" entries, "+bytes+" bytes");
    }
    private static Path safe(Path root,String name)throws IOException{
        Path relative=Path.of(name);
        Path path=root.resolve(relative).normalize();
        if(relative.isAbsolute()||!path.startsWith(root))throw new IOException("unsafe archive path");
        return path;
    }
}
