// Package tsbridge runs a Tailscale node inside the FM Streamer app, so the app's web page can
// be reached from the owner's tailnet over Wi-Fi or 4G (http://<tailnet-ip>/). A reverse proxy
// in the tailnet (for example nginx on a server) can then give it a public domain.
//
// It is built into an Android library with gomobile (see build.sh). The app calls Start once,
// SetInterfaces whenever the phone's networks change, and Status to show the state.
//
// Every request is passed to the app's own web server on 127.0.0.1:<port>, with the visitor's
// address in X-Forwarded-For (the app trusts that header only on loopback connections).
package tsbridge

import (
	"context"
	"encoding/json"
	"errors"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
	"tailscale.com/version"
)

// How long to wait before trying the tailnet listener again after it failed.
const retryDelay = 30 * time.Second

var (
	mu     sync.Mutex
	server *tsnet.Server
	cancel context.CancelFunc

	targetPort atomic.Int32

	ifMu       sync.Mutex
	interfaces []netmon.Interface
)

func init() {
	// Android doesn't let apps list network interfaces from native code, so the app sends them
	// from Kotlin (SetInterfaces), as the official Tailscale app does.
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		ifMu.Lock()
		defer ifMu.Unlock()
		if len(interfaces) == 0 {
			return nil, errors.New("tsbridge: no interfaces yet")
		}
		return append([]netmon.Interface(nil), interfaces...), nil
	})
}

// Start runs the node, keeping its state (the login) in dir. It returns at once; the node
// connects in the background. Calling it again while running does nothing.
func Start(dir, hostname string, port int) error {
	mu.Lock()
	defer mu.Unlock()
	targetPort.Store(int32(port))
	if server != nil {
		return nil
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	// Don't upload this node's logs to Tailscale. The library still needs a folder for its log
	// state, and finds none on Android by itself (it panics), so give it one.
	os.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	logsDir := filepath.Join(dir, "logs")
	if err := os.MkdirAll(logsDir, 0o700); err != nil {
		return err
	}
	os.Setenv("TS_LOGS_DIR", logsDir)
	s := &tsnet.Server{
		Dir:      dir,
		Hostname: hostname,
		Logf:     func(string, ...any) {}, // very chatty; UserLogf keeps the useful lines
		UserLogf: func(f string, a ...any) { log.Printf("tailscale: "+f, a...) },
	}
	if err := s.Start(); err != nil {
		return err
	}
	ctx, c := context.WithCancel(context.Background())
	server, cancel = s, c
	go turnFunnelOff(ctx, s)
	go serveTailnet(ctx, s)
	return nil
}

// serveTailnet serves plain HTTP on port 80 to devices in the tailnet, for a reverse proxy
// such as nginx on a server in the tailnet that gives the page its own domain. The tailnet
// already encrypts this traffic (WireGuard).
func serveTailnet(ctx context.Context, s *tsnet.Server) {
	for ctx.Err() == nil {
		ln, err := s.Listen("tcp", ":80")
		if err == nil {
			srv := &http.Server{Handler: proxy(), ConnContext: withVisitor, ReadHeaderTimeout: 10 * time.Second}
			go func() {
				<-ctx.Done()
				srv.Close()
			}()
			err = srv.Serve(ln)
		}
		if ctx.Err() != nil {
			return
		}
		log.Printf("tsbridge: tailnet listener: %v (trying again in %v)", err, retryDelay)
		select {
		case <-ctx.Done():
			return
		case <-time.After(retryDelay):
		}
	}
}

// SetTargetPort changes the local port requests go to (the app's port setting).
func SetTargetPort(port int) { targetPort.Store(int32(port)) }

// Stop shuts the node down. The login is kept for the next Start.
func Stop() {
	mu.Lock()
	s, c := server, cancel
	server, cancel = nil, nil
	mu.Unlock()
	if c != nil {
		c()
	}
	if s != nil {
		s.Close()
	}
}

// Status returns JSON for the app:
//
//	{"state":"NeedsLogin|Starting|Running|Stopped|...","authURL":"...","dnsName":"...","ip":"100.x.y.z","account":"..."}
func Status() string {
	mu.Lock()
	s := server
	mu.Unlock()
	out := map[string]any{"state": "Stopped"}
	if s != nil {
		if lc, err := s.LocalClient(); err == nil {
			ctx, c := context.WithTimeout(context.Background(), 5*time.Second)
			defer c()
			if st, err := lc.StatusWithoutPeers(ctx); err == nil {
				out["state"] = st.BackendState
				out["authURL"] = st.AuthURL
				if st.Self != nil {
					out["dnsName"] = trimDot(st.Self.DNSName)
					if u, ok := st.User[st.Self.UserID]; ok {
						out["account"] = u.LoginName
					}
					for _, ip := range st.Self.TailscaleIPs {
						if ip.Is4() {
							out["ip"] = ip.String()
						}
					}
				}
			} else {
				out["state"] = "Starting"
			}
		}
	}
	b, _ := json.Marshal(out)
	return string(b)
}

// iface is one network interface as sent from Kotlin.
type iface struct {
	Name     string   `json:"name"`
	Index    int      `json:"index"`
	MTU      int      `json:"mtu"`
	Up       bool     `json:"up"`
	Loopback bool     `json:"loopback"`
	P2P      bool     `json:"pointToPoint"`
	Mcast    bool     `json:"multicast"`
	Addrs    []string `json:"addrs"` // "192.168.1.5/24", "fe80::1/64"
}

// SetInterfaces takes the phone's network interfaces as a JSON array of iface, and tells the
// node the network changed (for example Wi-Fi went down and 4G took over).
func SetInterfaces(jsonList string) error {
	var in []iface
	if err := json.Unmarshal([]byte(jsonList), &in); err != nil {
		return err
	}
	list := make([]netmon.Interface, 0, len(in))
	for _, i := range in {
		var flags net.Flags
		if i.Up {
			flags |= net.FlagUp | net.FlagRunning
		}
		if i.Loopback {
			flags |= net.FlagLoopback
		}
		if i.P2P {
			flags |= net.FlagPointToPoint
		}
		if i.Mcast {
			flags |= net.FlagMulticast
		}
		addrs := []net.Addr{}
		for _, a := range i.Addrs {
			if p, err := netip.ParsePrefix(a); err == nil {
				addrs = append(addrs, &net.IPNet{IP: p.Addr().AsSlice(), Mask: net.CIDRMask(p.Bits(), p.Addr().BitLen())})
			}
		}
		list = append(list, netmon.Interface{
			Interface: &net.Interface{Index: i.Index, MTU: i.MTU, Name: i.Name, Flags: flags},
			AltAddrs:  addrs,
		})
	}
	ifMu.Lock()
	interfaces = list
	ifMu.Unlock()

	mu.Lock()
	s := server
	mu.Unlock()
	if s != nil {
		if nm, ok := s.Sys().NetMon.GetOK(); ok {
			nm.InjectEvent()
		}
	}
	return nil
}

type visitorKey struct{}

// withVisitor remembers the address of the tailnet device that connected.
func withVisitor(ctx context.Context, c net.Conn) context.Context {
	addr := c.RemoteAddr().String()
	if ap, err := netip.ParseAddrPort(addr); err == nil {
		addr = ap.Addr().Unmap().String()
	}
	return context.WithValue(ctx, visitorKey{}, addr)
}

// proxy passes requests to the app's web server. The app reads the listener's address from the
// last X-Forwarded-For entry. A reverse proxy in the tailnet may already have put the visitor
// there, so keep its last entry; the tailnet's devices are the owner's own. Otherwise it is the
// tailnet device itself.
func proxy() http.Handler {
	return &httputil.ReverseProxy{
		Rewrite: func(r *httputil.ProxyRequest) {
			target := &url.URL{Scheme: "http", Host: "127.0.0.1:" + strconv.Itoa(int(targetPort.Load()))}
			r.SetURL(target)
			r.Out.Host = r.In.Host
			visitor, _ := r.In.Context().Value(visitorKey{}).(string)
			if xff := r.In.Header.Get("X-Forwarded-For"); xff != "" {
				if i := strings.LastIndexByte(xff, ','); i >= 0 {
					xff = xff[i+1:]
				}
				if v := strings.TrimSpace(xff); v != "" {
					visitor = v
				}
			}
			if visitor != "" {
				r.Out.Header.Set("X-Forwarded-For", visitor)
			} else {
				r.Out.Header.Del("X-Forwarded-For")
			}
		},
		FlushInterval: -1, // the audio stream must not be buffered
		ErrorHandler: func(w http.ResponseWriter, r *http.Request, err error) {
			http.Error(w, "The radio phone's web page isn't running.", http.StatusBadGateway)
		},
	}
}

func trimDot(s string) string {
	if n := len(s); n > 0 && s[n-1] == '.' {
		return s[:n-1]
	}
	return s
}

// turnFunnelOff removes any public Funnel address an earlier version of the app opened. That
// setting is saved in the node's state and outlives the app, so clear it once the node runs.
func turnFunnelOff(ctx context.Context, s *tsnet.Server) {
	lc, err := s.LocalClient()
	if err != nil {
		return
	}
	for ctx.Err() == nil {
		if st, err := lc.StatusWithoutPeers(ctx); err == nil && st.BackendState == ipn.Running.String() {
			sc, err := lc.GetServeConfig(ctx)
			if err == nil && sc != nil && len(sc.AllowFunnel) > 0 {
				sc.AllowFunnel = nil
				if err = lc.SetServeConfig(ctx, sc); err == nil {
					log.Printf("tsbridge: public Funnel address turned off")
				}
			}
			if err == nil {
				return
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(5 * time.Second):
		}
	}
}

// SignIn starts a new sign-in and returns the Tailscale page to open in a browser. The node
// must be running (Start).
func SignIn() (string, error) {
	lc, err := localClient()
	if err != nil {
		return "", err
	}
	ctx, c := context.WithTimeout(context.Background(), 30*time.Second)
	defer c()
	if err := lc.StartLoginInteractive(ctx); err != nil {
		return "", err
	}
	for {
		if st, err := lc.StatusWithoutPeers(ctx); err == nil && st.AuthURL != "" {
			return st.AuthURL, nil
		}
		select {
		case <-ctx.Done():
			return "", errors.New("Tailscale didn't send a sign-in page in time")
		case <-time.After(500 * time.Millisecond):
		}
	}
}

// SignOut signs this phone out of the tailnet and removes it from the tailnet's machine list.
func SignOut() error {
	lc, err := localClient()
	if err != nil {
		return err
	}
	ctx, c := context.WithTimeout(context.Background(), 30*time.Second)
	defer c()
	return lc.Logout(ctx)
}

func localClient() (*local.Client, error) {
	mu.Lock()
	s := server
	mu.Unlock()
	if s == nil {
		return nil, errors.New("Tailscale isn't running")
	}
	return s.LocalClient()
}

// Version is the Tailscale library version, for the app's about text and logs.
func Version() string { return version.Short() }
