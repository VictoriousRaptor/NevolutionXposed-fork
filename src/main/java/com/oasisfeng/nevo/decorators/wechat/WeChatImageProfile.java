package com.oasisfeng.nevo.decorators.wechat;

/** APK-verified image descriptors. Each component still validates its complete runtime signatures. */
final class WeChatImageProfile {
    final String label, state, stateGet, simple, flow, result, remote, local, pathOwner, pathMethod, vfs;
    final String message, talker, sender, serverId;
    final String kernel, core, database, coreGet, query, manager, serviceBase, service,
            implementation, downloadGet, downloadInterface, download, callback;

    private WeChatImageProfile(String label, String[] thumbnail, String[] message, String[] download) {
        this.label = label;
        state = thumbnail[0]; simple = thumbnail[1]; flow = thumbnail[2]; result = thumbnail[3];
        remote = thumbnail[4]; local = thumbnail[5]; pathOwner = thumbnail[6];
        pathMethod = thumbnail[7]; vfs = thumbnail[8]; stateGet = thumbnail[9];
        this.message = message[0]; talker = message[1]; sender = message[2]; serverId = message[3];
        kernel = download[0]; core = download[1]; database = download[2]; coreGet = download[3];
        query = download[4]; manager = download[5]; serviceBase = download[6]; service = download[7];
        implementation = download[8]; downloadGet = download[9]; downloadInterface = download[10];
        this.download = download[11]; callback = download[12];
    }

    private WeChatImageProfile(String label, WeChatImageProfile source) {
        this.label = label;
        state = source.state; simple = source.simple; flow = source.flow; result = source.result;
        remote = source.remote; local = source.local; pathOwner = source.pathOwner;
        pathMethod = source.pathMethod; vfs = source.vfs; stateGet = source.stateGet;
        message = source.message; talker = source.talker; sender = source.sender; serverId = source.serverId;
        kernel = source.kernel; core = source.core; database = source.database; coreGet = source.coreGet;
        query = source.query; manager = source.manager; serviceBase = source.serviceBase; service = source.service;
        implementation = source.implementation; downloadGet = source.downloadGet; downloadInterface = source.downloadInterface;
        download = source.download; callback = source.callback;
    }

    private static final WeChatImageProfile WX80_3220 = new WeChatImageProfile("8.0.80/3220",
            new String[]{"bg5.z", "fr3.g", "ab0.l", "eg5.b", "s51.e", "oa0.d",
                    "g61.k0", "i4", "com.tencent.mm.vfs.z6", "f"},
            new String[]{"com.tencent.mm.storage.f9", "O0", "A0", "G0"},
            new String[]{"zp0.j1", "zp0.b0", "gg5.k0", "x", "f", "fi5.n0", "fi5.m",
                    "ma0.y", "la0.e", "Hj", "ma0.x", "g61.j", "ma0.w"});
    private static final WeChatImageProfile WX80_3200 = new WeChatImageProfile("8.0.80/3200",
            new String[]{"gh5.z", "ks3.g", "dc0.l", "jh5.b", "y61.e", "rb0.d",
                    "m71.k0", "z4", "com.tencent.mm.vfs.z6", "f"},
            new String[]{"com.tencent.mm.storage.f9", "P0", "D0", "I0"},
            new String[]{"fr0.j1", "fr0.b0", "lh5.k0", "x", "f", "kj5.n0", "kj5.m",
                    "pb0.y", "ob0.e", "Kj", "pb0.x", "m71.j", "pb0.w"});
    private static final WeChatImageProfile WX80_3202 = new WeChatImageProfile("8.0.80/3202", WX80_3200);
    private static final WeChatImageProfile WX79_3182 = new WeChatImageProfile("8.0.79/3182",
            new String[]{"gh5.z", "lr3.f", "sb0.l", "jh5.b", "h61.e", "gb0.d",
                    "v61.l0", "I3", "com.tencent.mm.vfs.z6", "f"},
            new String[]{"com.tencent.mm.storage.e9", "N0", "C0", "I0"},
            new String[]{"pq0.i1", "pq0.a0", "lh5.k0", "x", "f", "kj5.n0", "kj5.m",
                    "eb0.y", "db0.e", "Bj", "eb0.x", "v61.j", "eb0.w"});
    private static final WeChatImageProfile WX79_3183 = new WeChatImageProfile("8.0.79/3183", WX79_3182);
    private static final WeChatImageProfile WX79_3200 = new WeChatImageProfile("8.0.79/3200",
            new String[]{"jg5.z", "oq3.f", "sa0.l", "mg5.b", "h51.e", "ga0.d",
                    "v51.l0", "s4", "com.tencent.mm.vfs.z6", "f"},
            new String[]{"com.tencent.mm.storage.e9", "N0", "z0", "H0"},
            new String[]{"pp0.i1", "pp0.a0", "og5.k0", "x", "f", "ni5.n0", "ni5.m",
                    "ea0.y", "da0.e", "Bj", "ea0.x", "v51.j", "ea0.w"});
    private static final WeChatImageProfile WX72_3085 = new WeChatImageProfile("8.0.72/3085",
            new String[]{"v65.z", "yh3.f", "b80.m", "y65.b", "x01.e", "p70.d",
                    "m90.b", "oi", "com.tencent.mm.vfs.w6", "d"},
            new String[]{"com.tencent.mm.storage.f9", "O0", "C0", "I0"},
            new String[]{"em0.k1", "em0.c0", "s85.a0", "u", "a", "w85.n0", "w85.m",
                    "n70.y", "m70.e", "Bh", "n70.x", "l11.j", "n70.w"});
    private static final WeChatImageProfile WX77_3160 = new WeChatImageProfile("8.0.77/3160",
            new String[]{"pb5.z", "mn3.f", "n90.m", "sb5.b", "q31.e", "b90.d",
                    "e41.l0", "N2", "com.tencent.mm.vfs.a7", "d"},
            new String[]{"com.tencent.mm.storage.e9", "Q0", "A0", "K0"},
            new String[]{"ho0.j1", "ho0.b0", "ub5.k0", "v", "f", "sd5.n0", "sd5.m",
                    "z80.y", "y80.e", "Wi", "z80.x", "e41.j", "z80.w"});
    private static final WeChatImageProfile WX77_3141 = new WeChatImageProfile("8.0.77/3141",
            new String[]{"ld5.z", "gp3.f", "db0.m", "od5.b", "j51.e", "ra0.d",
                    "x51.l0", "d3", "com.tencent.mm.vfs.a7", "d"},
            new String[]{"com.tencent.mm.storage.e9", "N0", "C0", "J0"},
            new String[]{"yp0.k1", "yp0.c0", "qd5.k0", "v", "f", "of5.n0", "of5.m",
                    "pa0.y", "oa0.e", "ej", "pa0.x", "x51.j", "pa0.w"});

    static WeChatImageProfile forVersion(String name, long code) {
        if ("8.0.80".equals(name) && code == 3220) return WX80_3220;
        if ("8.0.80".equals(name) && code == 3202) return WX80_3202;
        if ("8.0.80".equals(name) && code == 3200) return WX80_3200;
        if ("8.0.79".equals(name) && code == 3182) return WX79_3182;
        if ("8.0.79".equals(name) && code == 3183) return WX79_3183;
        if ("8.0.79".equals(name) && code == 3200) return WX79_3200;
        if ("8.0.72".equals(name) && code == 3085) return WX72_3085;
        if ("8.0.77".equals(name) && code == 3160) return WX77_3160;
        if ("8.0.77".equals(name) && code == 3141) return WX77_3141;
        return null;
    }
    static final java.util.List<WeChatProfileSelector.Candidate<WeChatImageProfile>> CANDIDATES =
            java.util.Arrays.asList(candidate("8.0.80",3220), candidate("8.0.80",3200), candidate("8.0.80",3202),
                    candidate("8.0.79",3182), candidate("8.0.79",3183),
                    candidate("8.0.79",3200), candidate("8.0.72",3085),
                    candidate("8.0.77",3160), candidate("8.0.77",3141));
    private static WeChatProfileSelector.Candidate<WeChatImageProfile> candidate(String name, long code) {
        String id = "image-" + name + "/" + code;
        return new WeChatProfileSelector.Candidate<>(id,name,code,forVersion(name,code),
                code == 3183 ? "image-8.0.79/3182" : code == 3202 ? "image-8.0.80/3200" : id);
    }

}
