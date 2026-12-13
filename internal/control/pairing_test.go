package control

import (
	"encoding/base64"
	"encoding/json"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

func TestPairing(t *testing.T) {
	const token = "test-player-pairing-token"
	fp := strings.TrimSpace(strings.Repeat("1234 ", 16))
	start := time.Date(2026, 12, 13, 10, 0, 0, 0, time.UTC)
	now := start
	opts := Options{Token: token, Pairing: PairingOptions{
		Fingerprint: fp, Host: "player.example", Port: 8793, BoundIP: netip.MustParseAddr("192.168.0.2"),
		Now: func() time.Time { return now },
	}}

	t.Run("access and URI", func(t *testing.T) {
		s := newServer(t, opts)
		pairPost(t, s.Handler(), "/api/pair/code", "", "1", "", 401)
		pairPost(t, s.Handler(), "/api/pair/code", token, "", "", 403)
		pairPost(t, s.HTTPSHandler(), "/api/pair", "", "", `{"code":"wrong"}`, 403)
		pairPost(t, s.Handler(), "/api/pair", "", "1", `{"code":"wrong"}`, 404)
		disabled := newServer(t, Options{Token: token})
		pairPost(t, disabled.Handler(), "/api/pair/code", token, "1", "", 409)

		code := issuePairCode(t, s.HTTPSHandler(), token)
		if code.Fingerprint != fp || !code.ExpiresAt.Equal(start.Add(5*time.Minute)) {
			t.Fatal("wrong fingerprint or expiry")
		}
		if len(code.Code) != 16 || strings.Trim(code.Code, "0123456789ABCDEFGHJKMNPQRSTVWXYZ") != "" {
			t.Fatal("wrong code format")
		}
		if raw, err := base64.RawURLEncoding.Strict().DecodeString(code.Status); err != nil || len(raw) != 16 {
			t.Fatal("wrong status ID format")
		}
		const origin = "https://player.example:8793"
		if len(code.Origins) == 0 || code.Origins[0] != origin {
			t.Fatal("wrong first origin")
		}
		u, err := url.Parse(code.URI)
		if err != nil || u.Scheme != "iglomusic" || u.Host != "pair" || u.Path != "" {
			t.Fatal("wrong pairing URI")
		}
		q := u.Query()
		if len(q) != 4 || q.Get("v") != "1" || q.Get("origin") != origin ||
			q.Get("fp") != strings.Repeat("1234", 16) || q.Get("code") != code.Code {
			t.Fatal("wrong pairing URI values")
		}
		pairStatusRequest(t, s.Handler(), code.Status, "", 401)
		pairStatusRequest(t, s.HTTPSHandler(), code.Status, "wrong", 401)
		pairStatusRequest(t, s.Handler(), code.Code, token, 404)
		pairStatusRequest(t, disabled.Handler(), code.Status, token, 404)
		checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
		redeemPairCode(t, s, code.Status, 403)
		checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
	})

	t.Run("single use and case", func(t *testing.T) {
		s := newServer(t, opts)
		code := issuePairCode(t, s.Handler(), token)
		checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
		now = now.Add(time.Second)
		w := redeemPairCode(t, s, strings.ToLower(code.Code), 200)
		var got api.PairToken
		if json.Unmarshal(w.Body.Bytes(), &got) != nil || got.Token != token {
			t.Fatal("wrong pairing token")
		}
		checkPairStatus(t, s, token, code, api.PairPaired, now)
		redeemPairCode(t, s, code.Code, 403)
		checkPairStatus(t, s, token, code, api.PairPaired, now)
	})

	t.Run("parallel redemptions", func(t *testing.T) {
		s := newServer(t, opts)
		code := issuePairCode(t, s.Handler(), token)
		body, err := json.Marshal(api.PairRequest{Code: code.Code})
		if err != nil {
			t.Fatal(err)
		}
		handler := s.HTTPSHandler()
		const clients = 10
		begin := make(chan struct{})
		statuses := make(chan int, clients)
		poll := make(chan *httptest.ResponseRecorder, 1)
		go func() {
			<-begin
			poll <- readPairStatus(s.Handler(), code.Status, token)
		}()
		for range clients {
			go func() {
				r := httptest.NewRequest("POST", "/api/pair", strings.NewReader(string(body)))
				r.Header.Set("X-Iglo-Request", "1")
				r.Header.Set("Content-Type", "application/json")
				w := httptest.NewRecorder()
				<-begin
				handler.ServeHTTP(w, r)
				statuses <- w.Code
			}()
		}
		close(begin)
		var ok int
		for range clients {
			switch status := <-statuses; status {
			case 200:
				ok++
			case 403:
			default:
				t.Errorf("unexpected redemption status %d", status)
			}
		}
		if ok != 1 {
			t.Fatalf("%d successful redemptions, want 1", ok)
		}
		w := <-poll
		var got api.PairStatus
		if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &got) != nil ||
			(got.State != api.PairWaiting && got.State != api.PairPaired) {
			t.Fatal("concurrent read did not return waiting or paired")
		}
		checkPairStatus(t, s, token, code, api.PairPaired, now)
	})

	t.Run("body size and media type", func(t *testing.T) {
		s := newServer(t, opts)
		code := issuePairCode(t, s.Handler(), token)
		body, err := json.Marshal(api.PairRequest{Code: code.Code})
		if err != nil {
			t.Fatal(err)
		}
		for _, mediaType := range []string{"", "text/plain"} {
			r := httptest.NewRequest("POST", "/api/pair", strings.NewReader(string(body)))
			r.Header.Set("X-Iglo-Request", "1")
			r.Header.Set("Content-Type", mediaType)
			w := httptest.NewRecorder()
			s.HTTPSHandler().ServeHTTP(w, r)
			if w.Code != 415 {
				t.Errorf("Content-Type %q returned %d, want 415", mediaType, w.Code)
			}
		}
		exact := string(body) + strings.Repeat(" ", 256-len(body))
		pairPost(t, s.HTTPSHandler(), "/api/pair", "", "1", exact+" ", 400)
		pairPost(t, s.HTTPSHandler(), "/api/pair", "", "1", exact, 200)
	})

	t.Run("empty token", func(t *testing.T) {
		noToken := opts
		noToken.Token = ""
		s := newServer(t, noToken)
		code := issuePairCode(t, s.Handler(), "")
		checkPairStatus(t, s, "", code, api.PairWaiting, time.Time{})
		w := redeemPairCode(t, s, code.Code, 200)
		var got map[string]string
		if json.Unmarshal(w.Body.Bytes(), &got) != nil || len(got) != 1 {
			t.Fatal("wrong pairing response")
		}
		if value, ok := got["token"]; !ok || value != "" {
			t.Fatal("the token field must be an empty string")
		}
	})

	t.Run("expiry", func(t *testing.T) {
		s := newServer(t, opts)
		code := issuePairCode(t, s.Handler(), token)
		now = now.Add(5 * time.Minute)
		checkPairStatus(t, s, token, code, api.PairExpired, time.Time{})
		redeemPairCode(t, s, code.Code, 403)
	})

	t.Run("replacement", func(t *testing.T) {
		s := newServer(t, opts)
		old := issuePairCode(t, s.Handler(), token)
		code := issuePairCode(t, s.Handler(), token)
		if old.Status == code.Status {
			t.Fatal("new code reused the status ID")
		}
		checkPairStatus(t, s, token, old, api.PairReplaced, time.Time{})
		redeemPairCode(t, s, old.Code, 403)
		checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
		redeemPairCode(t, s, code.Code, 200)
		checkPairStatus(t, s, token, code, api.PairPaired, now)
		checkPairStatus(t, s, token, old, api.PairReplaced, time.Time{})
	})

	t.Run("five wrong tries", func(t *testing.T) {
		s := newServer(t, opts)
		code := issuePairCode(t, s.Handler(), token)
		for range 4 {
			redeemPairCode(t, s, "wrong", 403)
			checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
		}
		redeemPairCode(t, s, "wrong", 403)
		checkPairStatus(t, s, token, code, api.PairExpired, time.Time{})
		redeemPairCode(t, s, code.Code, 403)
		fresh := issuePairCode(t, s.Handler(), token)
		redeemPairCode(t, s, fresh.Code, 200)
	})

	t.Run("rolling limit across clients and codes", func(t *testing.T) {
		s := newServer(t, opts)
		redeemPairCode(t, s, "wrong", 403)
		now = now.Add(30 * time.Second)
		for i := range 9 {
			r := httptest.NewRequest("POST", "/api/pair", strings.NewReader(`{"code":"wrong"}`))
			r.RemoteAddr = "192.168.1." + strconv.Itoa(i+1) + ":12345"
			r.Header.Set("X-Iglo-Request", "1")
			r.Header.Set("Content-Type", "application/json")
			w := httptest.NewRecorder()
			s.HTTPSHandler().ServeHTTP(w, r)
			if w.Code != 403 {
				t.Fatalf("try %d returned %d, want 403", i+2, w.Code)
			}
		}
		code := issuePairCode(t, s.Handler(), token)
		w := redeemPairCode(t, s, code.Code, 429)
		checkPairStatus(t, s, token, code, api.PairWaiting, time.Time{})
		if got := w.Header().Get("Retry-After"); got != "30" {
			t.Fatalf("Retry-After = %q, want 30", got)
		}
		now = now.Add(30 * time.Second)
		redeemPairCode(t, s, code.Code, 200)
		w = redeemPairCode(t, s, code.Code, 429)
		if got := w.Header().Get("Retry-After"); got != "30" {
			t.Fatalf("Retry-After = %q, want 30", got)
		}
		checkPairStatus(t, s, token, code, api.PairPaired, now)
	})

	t.Run("outcome retention", func(t *testing.T) {
		for _, reason := range []string{"redeemed", "cancelled", "timeout", "replaced"} {
			t.Run(reason, func(t *testing.T) {
				now = start
				s := newServer(t, opts)
				code := issuePairCode(t, s.Handler(), token)
				now = now.Add(time.Minute)
				var pairedAt time.Time
				var state api.PairState
				switch reason {
				case "redeemed":
					redeemPairCode(t, s, code.Code, 200)
					pairedAt = now
					state = api.PairPaired
				case "cancelled":
					for range 5 {
						redeemPairCode(t, s, "wrong", 403)
					}
					state = api.PairExpired
				case "timeout":
					now = code.ExpiresAt
					state = api.PairExpired
				case "replaced":
					issuePairCode(t, s.Handler(), token)
					state = api.PairReplaced
				}
				now = now.Add(10*time.Minute - time.Nanosecond)
				checkPairStatus(t, s, token, code, state, pairedAt)
				now = now.Add(time.Nanosecond)
				pairStatusRequest(t, s.Handler(), code.Status, token, 404)
			})
		}
	})

	t.Run("entry cap", func(t *testing.T) {
		s := newServer(t, opts)
		var codes []api.PairCode
		for range 9 {
			codes = append(codes, issuePairCode(t, s.Handler(), token))
		}
		pairStatusRequest(t, s.Handler(), codes[0].Status, token, 404)
		for _, code := range codes[1:8] {
			checkPairStatus(t, s, token, code, api.PairReplaced, time.Time{})
		}
		checkPairStatus(t, s, token, codes[8], api.PairWaiting, time.Time{})
	})
}

func TestMatchPairCodeASCII(t *testing.T) {
	const code = "SS12M9XRB4TZ1HPW"
	if !matchPairCode(strings.ToLower(code), code) {
		t.Fatal("lowercase ASCII code did not match")
	}
	for _, invalid := range []string{"ſ" + code[1:], "ſ" + code[2:], code[1:], code + "A"} {
		if matchPairCode(invalid, code) {
			t.Error("code with non-ASCII characters or the wrong length matched")
		}
	}
}

func TestPairingLibrary(t *testing.T) {
	const origin = "https://library.invalid:8792"
	fp := strings.Repeat("1234", 16)
	for _, tt := range []struct {
		name, address, fingerprint string
		want                       bool
	}{
		{"HTTPS without token file", origin + "/", fp, true},
		{"HTTP", "http://library.invalid:8790", fp, false},
		{"HTTPS without fingerprint", origin, "", false},
		{"HTTPS with a path", origin + "/path", fp, false},
	} {
		t.Run(tt.name, func(t *testing.T) {
			s := newServer(t, Options{LibraryURL: tt.address, Pairing: PairingOptions{
				Fingerprint: fp, LibraryFingerprint: tt.fingerprint, Host: "player.example",
				Port: 8793, BoundIP: netip.MustParseAddr("192.0.2.1"),
			}})
			code := issuePairCode(t, s.Handler(), "")
			failed := redeemPairCode(t, s, "wrong", 403)
			if strings.Contains(failed.Body.String(), `"library"`) {
				t.Fatal("failed redeem exposed the library")
			}
			w := redeemPairCode(t, s, code.Code, 200)
			var got api.PairToken
			if json.Unmarshal(w.Body.Bytes(), &got) != nil || (got.Library != nil) != tt.want {
				t.Fatal("unexpected library in pairing response")
			}
			if tt.want && (*got.Library != (api.PairLibrary{Origin: origin, Fingerprint: fp}) ||
				strings.Count(w.Body.String(), `"token"`) != 1) {
				t.Fatal("wrong library details or unexpected library token")
			}
		})
	}
}

func TestPairingLibraryIsOmittedForRateLimitedAndExpiredCodes(t *testing.T) {
	now := time.Date(2026, 12, 13, 10, 0, 0, 0, time.UTC)
	fp := strings.Repeat("1234", 16)
	s := newServer(t, Options{LibraryURL: "https://library.invalid:8792", Pairing: PairingOptions{
		Fingerprint: fp, LibraryFingerprint: fp, Host: "player.example",
		Port: 8793, BoundIP: netip.MustParseAddr("192.0.2.1"),
		Now: func() time.Time { return now },
		ReadLibraryToken: func() (string, error) {
			t.Error("failed redeem read the library token")
			return "test_library_token", nil
		},
	}})
	issuePairCode(t, s.Handler(), "")
	for range pairTryLimit {
		redeemPairCode(t, s, "wrong", http.StatusForbidden)
	}
	code := issuePairCode(t, s.Handler(), "")
	limited := redeemPairCode(t, s, code.Code, http.StatusTooManyRequests)
	now = code.ExpiresAt
	expired := redeemPairCode(t, s, code.Code, http.StatusForbidden)
	for _, w := range []*httptest.ResponseRecorder{limited, expired} {
		var fields map[string]json.RawMessage
		if json.Unmarshal(w.Body.Bytes(), &fields) != nil || len(fields) != 1 || fields["error"] == nil {
			t.Fatalf("unexpected response fields for status %d", w.Code)
		}
	}
}

func TestPairingOrigins(t *testing.T) {
	const active = net.FlagUp | net.FlagRunning
	interfaces := func() ([]net.Interface, error) {
		return []net.Interface{
			{Index: 1, Name: "eth0", Flags: active},
			{Index: 2, Name: "eth1", Flags: net.FlagUp},
			{Index: 3, Name: "lo", Flags: active | net.FlagLoopback},
			{Index: 4, Name: "wlan0", Flags: active},
			{Index: 5, Name: "docker0", Flags: active},
			{Index: 6, Name: "br-docker", Flags: active},
			{Index: 7, Name: "veth0", Flags: active},
			{Index: 8, Name: "virbr0", Flags: active},
			{Index: 9, Name: "eth2", Flags: net.FlagRunning},
		}, nil
	}
	addresses := map[int][]string{
		1: {"192.168.8.4/24", "172.31.0.2/16", "172.32.0.2/16", "169.254.1.2/16", "100.64.1.2/10", "fd00::1/64"},
		2: {"10.99.0.1/24"},
		3: {"127.0.0.1/8", "10.98.0.1/24"},
		4: {"10.0.0.10/24", "10.0.0.2/24", "192.168.8.4/24", "8.8.8.8/24", "172.15.0.1/16"},
		5: {"172.17.0.1/16"},
		6: {"172.18.0.1/16"},
		7: {"172.19.0.1/16"},
		8: {"192.168.122.1/24"},
		9: {"10.97.0.1/24"},
	}
	addrs := func(link *net.Interface) ([]net.Addr, error) {
		var out []net.Addr
		for _, raw := range addresses[link.Index] {
			ip, subnet, err := net.ParseCIDR(raw)
			if err != nil {
				t.Fatal(err)
			}
			subnet.IP = ip
			out = append(out, subnet)
		}
		return out, nil
	}
	const lan = "https://192.168.8.4:9876"
	const name = "https://player.example:9876"
	const first = "https://10.0.0.2:9876"
	const second = "https://10.0.0.10:9876"
	const third = "https://172.31.0.2:9876"
	for _, tt := range []struct {
		name, host, route string
		want              []string
	}{
		{"default route first", "", "192.168.8.4", []string{lan, first, second, third}},
		{"preferred name", "player.example", "192.168.8.4", []string{name, lan, first, second, third}},
		{"duplicate preferred IP", "192.168.8.4", "192.168.8.4", []string{lan, first, second, third}},
		{"public default route", "", "203.0.113.1", []string{first, second, third, lan}},
		{"no default route", "", "", []string{first, second, third, lan}},
	} {
		t.Run(tt.name, func(t *testing.T) {
			opts := PairingOptions{Host: tt.host, Port: 9876, BoundIP: netip.IPv6Unspecified()}
			route := func() netip.Addr {
				ip, _ := netip.ParseAddr(tt.route)
				return ip
			}
			if got := pairingOrigins(opts, route, interfaces, addrs); !slices.Equal(got, tt.want) {
				t.Errorf("origins = %v, want %v", got, tt.want)
			}
		})
	}
}

func pairPost(t *testing.T, handler http.Handler, path, token, guard, body string, status int) *httptest.ResponseRecorder {
	t.Helper()
	r := httptest.NewRequest("POST", "https://player.example"+path, strings.NewReader(body))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("X-Iglo-Request", guard)
	if token != "" {
		r.Header.Set("Authorization", "Bearer "+token)
	}
	w := httptest.NewRecorder()
	handler.ServeHTTP(w, r)
	if w.Code != status {
		t.Fatalf("%s returned %d, want %d", path, w.Code, status)
	}
	return w
}

func issuePairCode(t *testing.T, handler http.Handler, token string) api.PairCode {
	t.Helper()
	w := pairPost(t, handler, "/api/pair/code", token, "1", "", 200)
	var code api.PairCode
	if json.Unmarshal(w.Body.Bytes(), &code) != nil {
		t.Fatal("invalid pairing code response")
	}
	return code
}

func redeemPairCode(t *testing.T, s *Server, code string, status int) *httptest.ResponseRecorder {
	t.Helper()
	body, err := json.Marshal(api.PairRequest{Code: code})
	if err != nil {
		t.Fatal(err)
	}
	return pairPost(t, s.HTTPSHandler(), "/api/pair", "", "1", string(body), status)
}

func readPairStatus(handler http.Handler, id, token string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(http.MethodGet, "/api/pair/status/"+id, nil)
	if token != "" {
		r.Header.Set("Authorization", "Bearer "+token)
	}
	w := httptest.NewRecorder()
	handler.ServeHTTP(w, r)
	return w
}

func pairStatusRequest(t *testing.T, handler http.Handler, id, token string, want int) *httptest.ResponseRecorder {
	t.Helper()
	w := readPairStatus(handler, id, token)
	if w.Code != want {
		t.Fatalf("pairing status returned %d, want %d", w.Code, want)
	}
	return w
}

func checkPairStatus(t *testing.T, s *Server, token string, code api.PairCode, state api.PairState, pairedAt time.Time) {
	t.Helper()
	w := pairStatusRequest(t, s.Handler(), code.Status, token, 200)
	var got api.PairStatus
	if err := json.Unmarshal(w.Body.Bytes(), &got); err != nil {
		t.Fatal("invalid pairing status response")
	}
	if got.State != state || !got.ExpiresAt.Equal(code.ExpiresAt) {
		t.Fatalf("got state %q and expiry %s, want %q and %s", got.State, got.ExpiresAt, state, code.ExpiresAt)
	}
	if !pairedAt.IsZero() && (got.PairedAt == nil || !got.PairedAt.Equal(pairedAt)) {
		t.Fatalf("got pairedAt %v, want %s", got.PairedAt, pairedAt)
	}
	wantFields := 2
	if !pairedAt.IsZero() {
		wantFields++
	}
	var fields map[string]json.RawMessage
	if json.Unmarshal(w.Body.Bytes(), &fields) != nil || len(fields) != wantFields {
		t.Fatal("unexpected fields in pairing status")
	}
}
