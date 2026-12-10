package phone

import (
	"io/fs"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestHandler(t *testing.T) {
	handler := Handler()
	for _, test := range []struct {
		method string
		path   string
		status int
		kind   string
	}{
		{"GET", "/", 200, "text/html"},
		{"GET", "/phone/app/app.mjs", 200, "text/javascript"},
		{"GET", "/phone/app/app.css", 200, "text/css"},
		{"GET", "/phone/components/library/library.mjs", 200, "text/javascript"},
		{"GET", "/phone/fonts/plus-jakarta-sans-latin.woff2", 200, "font/woff2"},
		{"GET", "/phone/fonts/OFL.txt", 200, "text/plain"},
		{"GET", "/phone/", 404, ""},
		{"GET", "/phone/app", 404, ""},
		{"GET", "/phone/missing.mjs", 404, ""},
		{"GET", "/phone/../phone.go", 404, ""},
		{"GET", "/phone/app/../../phone.go", 404, ""},
		{"GET", "/api/state", 404, ""},
		{"GET", "/not-a-page", 404, ""},
		{"POST", "/", 405, ""},
		{"PUT", "/phone/app/app.css", 405, ""},
	} {
		t.Run(test.method+test.path, func(t *testing.T) {
			w := httptest.NewRecorder()
			handler.ServeHTTP(w, httptest.NewRequest(test.method, test.path, nil))
			if w.Code != test.status {
				t.Fatalf("got %d, want %d", w.Code, test.status)
			}
			if test.kind != "" && !strings.HasPrefix(w.Header().Get("Content-Type"), test.kind) {
				t.Fatalf("wrong content type: %s", w.Header().Get("Content-Type"))
			}
			if test.status == 200 {
				policy := w.Header().Get("Content-Security-Policy")
				if !strings.Contains(policy, "connect-src 'self'") || !strings.Contains(policy, "font-src 'self'") {
					t.Fatal("missing content security policy")
				}
				if w.Header().Get("X-Content-Type-Options") != "nosniff" {
					t.Fatal("missing nosniff")
				}
			}
			if test.status == 405 && w.Header().Get("Allow") != http.MethodGet {
				t.Fatal("missing allowed method")
			}
		})
	}
}

func TestEveryEmbeddedAssetIsServed(t *testing.T) {
	handler := Handler()
	err := fs.WalkDir(assets, "assets", func(name string, entry fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if entry.IsDir() {
			return nil
		}
		if strings.Contains(name, "_test") {
			t.Fatalf("test embedded in assets: %s", name)
		}
		url := "/phone/" + strings.TrimPrefix(name, "assets/")
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, httptest.NewRequest(http.MethodGet, url, nil))
		if w.Code != http.StatusOK || w.Body.Len() == 0 {
			t.Errorf("asset %s: status %d, bytes %d", name, w.Code, w.Body.Len())
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}
