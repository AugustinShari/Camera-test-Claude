// lien4g : relie deux interfaces réseau virtuelles en imitant une liaison mobile (latence, gigue, pertes, débit, coupures).
// Les réglages sont relus en direct dans un fichier : « latence=30 gigue=10 perte=1 montant=12 descendant=40 coupe=0 »
// (millisecondes dans chaque sens, pour cent, Mbit/s).
package main

import (
	"fmt"
	"math/rand"
	"os"
	"strconv"
	"strings"
	"sync/atomic"
	"syscall"
	"time"
	"unsafe"
)

type reglages struct{ latence, gigue, perte, montant, descendant, coupe float64 }

var cur atomic.Pointer[reglages]

func ouvrir(nom string) *os.File {
	fd, err := syscall.Open("/dev/net/tun", syscall.O_RDWR|syscall.O_NONBLOCK, 0)
	if err != nil { panic(err) }
	var ifr [40]byte
	copy(ifr[:15], nom)
	*(*uint16)(unsafe.Pointer(&ifr[16])) = 0x0001 | 0x1000 // IFF_TUN | IFF_NO_PI
	if _, _, e := syscall.Syscall(syscall.SYS_IOCTL, uintptr(fd), 0x400454ca, uintptr(unsafe.Pointer(&ifr[0]))); e != 0 { panic(e) }
	return os.NewFile(uintptr(fd), nom)
}

func lire(f string) {
	r := reglages{latence: 1, montant: 1000, descendant: 1000}
	b, _ := os.ReadFile(f)
	for _, kv := range strings.Fields(string(b)) {
		k, v, _ := strings.Cut(kv, "=")
		x, _ := strconv.ParseFloat(v, 64)
		switch k { case "latence": r.latence = x; case "gigue": r.gigue = x; case "perte": r.perte = x; case "montant": r.montant = x; case "descendant": r.descendant = x; case "coupe": r.coupe = x }
	}
	cur.Store(&r)
}

type paquet struct { b []byte; a time.Time }

func sens(de, vers *os.File, montant bool) {
	file := make(chan paquet, 20000)
	go func() { for p := range file { if d := time.Until(p.a); d > 0 { time.Sleep(d) }; if cur.Load().coupe == 0 { vers.Write(p.b) } } }()
	var libre, dernier time.Time
	buf := make([]byte, 65536)
	for {
		n, err := de.Read(buf)
		if err != nil { return }
		r := cur.Load()
		if r.coupe != 0 || rand.Float64()*100 < r.perte { continue }
		debit := r.descendant; if montant { debit = r.montant }
		t := time.Now()
		if libre.Before(t) { libre = t }
		if libre.Sub(t) > 400*time.Millisecond { continue } // file de l'antenne pleine
		libre = libre.Add(time.Duration(float64(n*8) / debit * 1000)) // Mbit/s -> ns
		a := libre.Add(time.Duration((r.latence + rand.Float64()*r.gigue) * 1e6))
		if a.Before(dernier) { a = dernier }
		dernier = a
		file <- paquet{append([]byte(nil), buf[:n]...), a}
	}
}

func main() {
	a, b, f := os.Args[1], os.Args[2], os.Args[3]
	lire(f)
	x, y := ouvrir(a), ouvrir(b)
	fmt.Println("pret")
	go sens(x, y, true)
	go sens(y, x, false)
	for { time.Sleep(50 * time.Millisecond); lire(f) }
}
