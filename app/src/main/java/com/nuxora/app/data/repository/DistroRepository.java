package com.nuxora.app.data.repository;

import com.nuxora.app.R;
import com.nuxora.app.data.model.Distro;

import java.util.ArrayList;
import java.util.List;

public class DistroRepository {

    public static List<Distro> getBuiltInDistros() {
        List<Distro> list = new ArrayList<>();

        // 1. Ubuntu
        Distro ubuntu = new Distro(
                "ubuntu",
                "Ubuntu",
                "22.04 / 24.04 LTS",
                "Distro paling populer, sangat ramah pemula, dukungan paket software APT terlengkap.",
                R.drawable.ic_distro_ubuntu
        );
        ubuntu.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Ubuntu/arm64/ubuntu-rootfs-arm64.tar.xz");
        ubuntu.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Ubuntu/armhf/ubuntu-rootfs-armhf.tar.xz");
        ubuntu.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Ubuntu/amd64/ubuntu-rootfs-amd64.tar.xz");
        ubuntu.addRootfsUrl("i386", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Ubuntu/i386/ubuntu-rootfs-i386.tar.xz");
        list.add(ubuntu);

        // 2. Debian
        Distro debian = new Distro(
                "debian",
                "Debian",
                "12 (Bookworm)",
                "Batu fondasi dari banyak distro Linux, terkenal sangat stabil, ringan, dan andal.",
                R.drawable.ic_distro_debian
        );
        debian.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Debian/arm64/debian-rootfs-arm64.tar.xz");
        debian.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Debian/armhf/debian-rootfs-armhf.tar.xz");
        debian.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Debian/amd64/debian-rootfs-amd64.tar.xz");
        debian.addRootfsUrl("i386", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Debian/i386/debian-rootfs-i386.tar.xz");
        list.add(debian);

        // 3. Kali Linux
        Distro kali = new Distro(
                "kali",
                "Kali Linux",
                "Rolling",
                "Distro khusus ethical hacking, cybersecurity, penetration testing, dan digital forensics.",
                R.drawable.ic_distro_kali
        );
        kali.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Kali/arm64/kali-rootfs-arm64.tar.xz");
        kali.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Kali/armhf/kali-rootfs-armhf.tar.xz");
        kali.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Kali/amd64/kali-rootfs-amd64.tar.xz");
        kali.addRootfsUrl("i386", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Kali/i386/kali-rootfs-i386.tar.xz");
        list.add(kali);

        // 4. Alpine Linux
        Distro alpine = new Distro(
                "alpine",
                "Alpine Linux",
                "3.19",
                "Ukuran ekstra mungil (~5MB), menggunakan musl libc & BusyBox, konsumsi RAM super hemat.",
                R.drawable.ic_distro_alpine
        );
        alpine.setDefaultShell("/bin/sh");
        alpine.addRootfsUrl("arm64", "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/aarch64/alpine-minirootfs-3.19.1-aarch64.tar.gz");
        alpine.addRootfsUrl("armhf", "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/armv7/alpine-minirootfs-3.19.1-armv7.tar.gz");
        alpine.addRootfsUrl("amd64", "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/x86_64/alpine-minirootfs-3.19.1-x86_64.tar.gz");
        alpine.addRootfsUrl("i386", "https://dl-cdn.alpinelinux.org/alpine/v3.19/releases/x86/alpine-minirootfs-3.19.1-x86.tar.gz");
        list.add(alpine);

        // 5. Arch Linux
        Distro arch = new Distro(
                "arch",
                "Arch Linux",
                "Latest",
                "Distro rolling release dengan paket perangkat lunak paling mutakhir dan manajer paket pacman.",
                R.drawable.ic_distro_arch
        );
        arch.addRootfsUrl("arm64", "https://ca.us.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz");
        arch.addRootfsUrl("armhf", "https://ca.us.mirror.archlinuxarm.org/os/ArchLinuxARM-armv7-latest.tar.gz");
        list.add(arch);

        // 6. Fedora
        Distro fedora = new Distro(
                "fedora",
                "Fedora Linux",
                "Cloud Base",
                "Distro dari Red Hat dengan teknologi Linux terbaru dan manajer paket DNF.",
                R.drawable.ic_distro_fedora
        );
        fedora.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Fedora/arm64/fedora-rootfs-arm64.tar.xz");
        fedora.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Fedora/amd64/fedora-rootfs-amd64.tar.xz");
        list.add(fedora);

        // 7. openSUSE
        Distro opensuse = new Distro(
                "opensuse",
                "openSUSE Leap",
                "Leap 15.x",
                "Distro tangguh enterprise dengan manajer paket Zypper dan YaST.",
                R.drawable.ic_distro_opensuse
        );
        opensuse.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/openSUSE/Leap/arm64/openSUSE-Leap-rootfs-arm64.tar.xz");
        opensuse.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/openSUSE/Leap/armhf/openSUSE-Leap-rootfs-armhf.tar.xz");
        opensuse.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/openSUSE/Leap/amd64/openSUSE-Leap-rootfs-amd64.tar.xz");
        list.add(opensuse);

        // 8. Parrot OS
        Distro parrot = new Distro(
                "parrot",
                "Parrot OS",
                "Security 6",
                "Distro keamanan berbasis Debian dengan perkakas cybersecurity, privasi, dan software development.",
                R.drawable.ic_distro_parrot
        );
        parrot.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Parrot/arm64/parrot-rootfs-arm64.tar.xz");
        parrot.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Parrot/armhf/parrot-rootfs-armhf.tar.xz");
        parrot.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Parrot/amd64/parrot-rootfs-amd64.tar.xz");
        parrot.addRootfsUrl("i386", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Parrot/i386/parrot-rootfs-i386.tar.xz");
        list.add(parrot);

        // 9. Void Linux
        Distro voidLinux = new Distro(
                "void",
                "Void Linux",
                "Rolling (glibc)",
                "Distro independen super cepat dengan manajer paket XBPS dan runit init system yang sangat hemat RAM.",
                R.drawable.ic_distro_void
        );
        voidLinux.setDefaultShell("/bin/sh");
        voidLinux.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Void/arm64/void-arm64-ROOTFS-20250202.tar.xz");
        voidLinux.addRootfsUrl("armhf", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Void/armhf/void-armhf-ROOTFS-20250202.tar.xz");
        voidLinux.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Void/amd64/void-amd64-ROOTFS-20250202.tar.xz");
        voidLinux.addRootfsUrl("i386", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/Void/i386/void-i386-ROOTFS-20250202.tar.xz");
        list.add(voidLinux);

        // 10. CentOS Stream
        Distro centos = new Distro(
                "centos",
                "CentOS Stream",
                "9 (Stream)",
                "Distro platform upstream Red Hat Enterprise Linux (RHEL) untuk server dan enterprise workloads.",
                R.drawable.ic_distro_centos
        );
        centos.addRootfsUrl("arm64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/CentOS_Stream/arm64/centos_stream-rootfs-arm64.tar.xz");
        centos.addRootfsUrl("amd64", "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/master/Rootfs/CentOS_Stream/amd64/centos_stream-rootfs-amd64.tar.xz");
        list.add(centos);

        return list;
    }

    public static Distro findById(String id) {
        for (Distro d : getBuiltInDistros()) {
            if (d.getId().equalsIgnoreCase(id)) {
                return d;
            }
        }
        return null;
    }

    public static int getIconResForKey(String distroKey) {
        if (distroKey == null || distroKey.isEmpty()) {
            return R.drawable.ic_distro_generic;
        }
        String key = distroKey.toLowerCase();
        if (key.contains("ubuntu")) return R.drawable.ic_distro_ubuntu;
        if (key.contains("debian")) return R.drawable.ic_distro_debian;
        if (key.contains("kali")) return R.drawable.ic_distro_kali;
        if (key.contains("alpine")) return R.drawable.ic_distro_alpine;
        if (key.contains("arch")) return R.drawable.ic_distro_arch;
        if (key.contains("fedora")) return R.drawable.ic_distro_fedora;
        if (key.contains("opensuse") || key.contains("suse")) return R.drawable.ic_distro_opensuse;
        if (key.contains("parrot")) return R.drawable.ic_distro_parrot;
        if (key.contains("void")) return R.drawable.ic_distro_void;
        if (key.contains("centos")) return R.drawable.ic_distro_centos;
        return R.drawable.ic_distro_generic;
    }
}
