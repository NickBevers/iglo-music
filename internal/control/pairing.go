package control

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/base32"
	"encoding/base64"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

const (
	pairCodeLifetime = 5 * time.Minute
	pairWrongLimit   = 5
	pairTryWindow    = time.Minute
	pairTryLimit     = 10
	pairCodeLength   = 16
	pairBodyLimit    = 256
	pairStatusTTL    = 10 * time.Minute
	pairStatusLimit  = 8
)

var pairEncoding = base32.NewEncoding("0123456789ABCDEFGHJKMNPQRSTVWXYZ")

// PairingOptions describes the HTTPS listener. An empty fingerprint disables pairing.
type PairingOptions struct {
	Fingerprint        string
	Host               string
	Port               int
	BoundIP            netip.Addr
	Now                func() time.Time
	LibraryFingerprint string
	ReadLibraryToken   func() (string, error)
}

type pairing struct {
	opts PairingOptions

	mu       sync.Mutex
	code     string
	wrong    int
	attempts []time.Time
	// The latest entry is the active code while code is set.
	statuses []pairStatusEntry
}

type pairStatusEntry struct {
	id        string
	state     api.PairState
	expiresAt time.Time
	endedAt   time.Time
}

func newPairing(opts PairingOptions) *pairing {
	if opts.Now == nil {
		opts.Now = time.Now
	}
	return &pairing{opts: opts}
}

func (p *pairing) issue() api.PairCode {
	p.mu.Lock()
	defer p.mu.Unlock()

	now := p.opts.Now()
	p.pruneStatuses(now)
	if p.code != "" {
		p.finishCode(api.PairReplaced, now)
	}
	if p.statuses == nil {
		p.statuses = make([]pairStatusEntry, 0, pairStatusLimit)
	}
	if len(p.statuses) == pairStatusLimit {
		p.statuses = slices.Delete(p.statuses, 0, 1)
	}

	var raw [10]byte
	rand.Read(raw[:])
	var statusRaw [16]byte
	rand.Read(statusRaw[:])
	id := base64.RawURLEncoding.EncodeToString(statusRaw[:])
	expires := now.Add(pairCodeLifetime)
	p.statuses = append(p.statuses, pairStatusEntry{id: id, state: api.PairWaiting, expiresAt: expires})
	p.code = pairEncoding.EncodeToString(raw[:])
	p.wrong = 0
	return api.PairCode{Code: p.code, Status: id, ExpiresAt: expires.UTC()}
}

func (p *pairing) finishCode(state api.PairState, now time.Time) {
	entry := &p.statuses[len(p.statuses)-1]
	entry.state = state
	entry.endedAt = now
	p.code = ""
}

func (p *pairing) pruneStatuses(now time.Time) {
	if p.code != "" {
		expires := p.statuses[len(p.statuses)-1].expiresAt
		if !now.Before(expires) {
			p.finishCode(api.PairExpired, expires)
		}
	}
	p.statuses = slices.DeleteFunc(p.statuses, func(entry pairStatusEntry) bool {
		return entry.state != api.PairWaiting && !now.Before(entry.endedAt.Add(pairStatusTTL))
	})
}

func (p *pairing) status(id string) (api.PairStatus, bool) {
	p.mu.Lock()
	defer p.mu.Unlock()

	p.pruneStatuses(p.opts.Now())
	for _, entry := range p.statuses {
		if entry.id == id {
			result := api.PairStatus{State: entry.state, ExpiresAt: entry.expiresAt.UTC()}
			if entry.state == api.PairPaired {
				pairedAt := entry.endedAt.UTC()
				result.PairedAt = &pairedAt
			}
			return result, true
		}
	}
	return api.PairStatus{}, false
}

func (p *pairing) redeem(code string) (bool, time.Duration) {
	p.mu.Lock()
	defer p.mu.Unlock()

	now := p.opts.Now()
	if len(p.attempts) == pairTryLimit {
		if retry := p.attempts[0].Add(pairTryWindow).Sub(now); retry > 0 {
			return false, retry
		}
		copy(p.attempts, p.attempts[1:])
		p.attempts = p.attempts[:pairTryLimit-1]
	}
	p.attempts = append(p.attempts, now)

	p.pruneStatuses(now)
	if p.code == "" {
		return false, 0
	}
	if matchPairCode(code, p.code) {
		p.finishCode(api.PairPaired, now)
		return true, 0
	}
	p.wrong++
	if p.wrong == pairWrongLimit {
		p.finishCode(api.PairExpired, now)
	}
	return false, 0
}

func matchPairCode(code, want string) bool {
	if len(code) != pairCodeLength {
		return false
	}
	var folded [pairCodeLength]byte
	for i := range len(code) {
		c := code[i]
		if c > 127 {
			return false
		}
		if c >= 'a' && c <= 'z' {
			c -= 'a' - 'A'
		}
		folded[i] = c
	}
	return subtle.ConstantTimeCompare(folded[:], []byte(want)) == 1
}

func (s *Server) makePairCode(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		methodError(w, "POST")
		return
	}
	p := s.pair
	if p == nil {
		fail(w, http.StatusConflict, "HTTPS is off")
		return
	}
	origins := pairingOrigins(p.opts, defaultRouteIP, net.Interfaces, (*net.Interface).Addrs)
	if len(origins) == 0 {
		fail(w, http.StatusConflict, "no address is available for pairing. Set -pair-host")
		return
	}
	code := p.issue()
	query := url.Values{
		"v":      {"1"},
		"origin": {origins[0]},
		"fp":     {strings.ReplaceAll(p.opts.Fingerprint, " ", "")},
		"code":   {code.Code},
	}
	uri := url.URL{Scheme: "iglomusic", Host: "pair", RawQuery: query.Encode()}
	code.Fingerprint = p.opts.Fingerprint
	code.Origins = origins
	code.URI = uri.String()
	send(w, code)
}

func (s *Server) pairStatus(w http.ResponseWriter, r *http.Request, id string) {
	if r.Method != http.MethodGet {
		methodError(w, "GET")
		return
	}
	if s.pair != nil {
		if status, ok := s.pair.status(id); ok {
			send(w, status)
			return
		}
	}
	fail(w, http.StatusNotFound, "unknown pairing status")
}

func (s *Server) redeemPairCode(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		methodError(w, "POST")
		return
	}
	if r.Header.Get("X-Iglo-Request") != "1" {
		fail(w, http.StatusForbidden, "X-Iglo-Request: 1 is needed")
		return
	}
	var body api.PairRequest
	if !receive(w, r, &body, pairBodyLimit) {
		return
	}
	ok, retry := s.pair.redeem(body.Code)
	if retry > 0 {
		seconds := (retry + time.Second - 1) / time.Second
		w.Header().Set("Retry-After", strconv.Itoa(int(seconds)))
		fail(w, http.StatusTooManyRequests, "too many pairing tries")
		return
	}
	if !ok {
		fail(w, http.StatusForbidden, "the pairing code is invalid or expired")
		return
	}
	send(w, api.PairToken{Token: s.opts.Token, Library: s.libraryForPairing()})
}

func (s *Server) libraryForPairing() *api.PairLibrary {
	if s.pairLibraryOrigin == "" {
		return nil
	}
	library := &api.PairLibrary{Origin: s.pairLibraryOrigin, Fingerprint: s.opts.Pairing.LibraryFingerprint}
	if read := s.opts.Pairing.ReadLibraryToken; read != nil {
		token, err := read()
		if err != nil {
			return nil
		}
		library.Token = token
	}
	return library
}

var pairDNSName = regexp.MustCompile(`^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$`)

// ValidPairHost reports whether the optional host can form a pairing origin.
func ValidPairHost(host string) bool {
	if host == "" {
		return true
	}
	ip, err := netip.ParseAddr(host)
	if (err != nil || ip.Zone() != "") && !pairDNSName.MatchString(host) {
		return false
	}
	// Any decimal port has the same effect on how the host is parsed.
	const port = 0
	u, err := url.Parse(pairingOrigin(host, port))
	return err == nil && u.Host == net.JoinHostPort(host, strconv.Itoa(port))
}

func pairingOrigin(host string, port int) string {
	u := url.URL{Scheme: "https", Host: net.JoinHostPort(host, strconv.Itoa(port))}
	return u.String()
}

func defaultRouteIP() netip.Addr {
	conn, err := net.Dial("udp", "192.0.2.1:9")
	if err != nil {
		return netip.Addr{}
	}
	defer conn.Close()
	return conn.LocalAddr().(*net.UDPAddr).AddrPort().Addr().Unmap()
}

func pairingOrigins(opts PairingOptions, route func() netip.Addr, interfaces func() ([]net.Interface, error), addrs func(*net.Interface) ([]net.Addr, error)) []string {
	var origins []string
	if opts.Host != "" {
		origins = append(origins, pairingOrigin(opts.Host, opts.Port))
	}
	hostIP, _ := netip.ParseAddr(opts.Host)
	if ip := opts.BoundIP; ip.IsValid() && !ip.IsUnspecified() {
		if ip != hostIP {
			origins = append(origins, pairingOrigin(ip.String(), opts.Port))
		}
		return origins
	}

	primary := route()
	if primary.Is4() && primary.IsPrivate() && primary != hostIP {
		origins = append(origins, pairingOrigin(primary.String(), opts.Port))
	}
	links, _ := interfaces()
	var ips []netip.Addr
	for _, link := range links {
		const active = net.FlagUp | net.FlagRunning
		if link.Flags&active != active || link.Flags&net.FlagLoopback != 0 ||
			strings.HasPrefix(link.Name, "docker") || strings.HasPrefix(link.Name, "br-") ||
			strings.HasPrefix(link.Name, "veth") || strings.HasPrefix(link.Name, "virbr") {
			continue
		}
		addresses, err := addrs(&link)
		if err != nil {
			continue
		}
		for _, address := range addresses {
			prefix, err := netip.ParsePrefix(address.String())
			ip := prefix.Addr().Unmap()
			if err == nil && ip.Is4() && ip.IsPrivate() && ip != primary && ip != hostIP {
				ips = append(ips, ip)
			}
		}
	}
	slices.SortFunc(ips, netip.Addr.Compare)
	for _, ip := range slices.Compact(ips) {
		origins = append(origins, pairingOrigin(ip.String(), opts.Port))
	}
	return origins
}
