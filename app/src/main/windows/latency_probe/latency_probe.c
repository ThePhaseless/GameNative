// LatencyProbe: full-screen window that is white while any input is held
// (key, mouse button or gamepad button) and black otherwise. The host times
// its injected input against the frames it receives; the probe also writes
// QueryPerformanceCounter timestamps to latency_probe.log next to the exe.
//
// Log records, one per line, '\n' endings, flushed after every line:
//   # LatencyProbe 1 qpf=<int64> render=<d3d11|gdi> xinput=<dll|none> size=<W>x<H>
//   F <qpc> <1|0>                          focus gained / lost
//   P <qpc> <index>                        first successful XInputGetState(index)
//   E <qpcInput> <qpcPresent> <key|mouse|pad> <1|0>   level change shown on screen
//   X <qpc> <text>                         error
//
// d3d11 and xinput are loaded at run time so the exe starts without them
// (GDI fallback, no gamepad). The command line is ignored: the app appends
// container exec args to it. ESC does not quit; the app closes the probe.
// Build: tools/build-latency-probe.sh
#define COBJMACROS
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <xinput.h>
#include <stdio.h>
#include <string.h>

typedef DWORD(WINAPI *PFN_XINPUT_GET_STATE)(DWORD, XINPUT_STATE *);

static FILE *g_log;
static BYTE g_keys[256];
static WPARAM g_mouseMask;

static long long qpc(void) {
    LARGE_INTEGER t;
    QueryPerformanceCounter(&t);
    return t.QuadPart;
}

// Every line is flushed so the host can read it at once.
static void logLine(const char *line) {
    if (!g_log) return;
    fputs(line, g_log);
    fputc('\n', g_log);
    fflush(g_log);
}

static void openLog(void) {
    wchar_t path[MAX_PATH + 32];
    DWORD n = GetModuleFileNameW(NULL, path, MAX_PATH);
    if (n == 0 || n >= MAX_PATH) return;
    wchar_t *slash = wcsrchr(path, L'\\');
    wchar_t *fwd = wcsrchr(path, L'/');
    if (fwd > slash) slash = fwd;
    wcscpy(slash ? slash + 1 : path, L"latency_probe.log");
    // Binary append keeps the '\n' endings the host parser expects.
    g_log = _wfopen(path, L"ab");
}

static void logFocus(int gained) {
    char buf[64];
    snprintf(buf, sizeof buf, "F %lld %d", qpc(), gained);
    logLine(buf);
}

static void logError(const char *what, HRESULT hr) {
    char buf[128];
    snprintf(buf, sizeof buf, "X %lld %s 0x%08lX", qpc(), what, (unsigned long)hr);
    logLine(buf);
}

static void onMouse(HWND h, WPARAM w, int down) {
    g_mouseMask = w & (MK_LBUTTON | MK_RBUTTON | MK_MBUTTON);
    if (down) SetCapture(h);
    else if (!g_mouseMask) ReleaseCapture();
}

static LRESULT CALLBACK wndproc(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_KEYDOWN: case WM_SYSKEYDOWN: g_keys[w & 0xFF] = 1; return 0;
    case WM_KEYUP: case WM_SYSKEYUP: g_keys[w & 0xFF] = 0; return 0;
    case WM_LBUTTONDOWN: case WM_RBUTTONDOWN: case WM_MBUTTONDOWN: onMouse(h, w, 1); return 0;
    case WM_LBUTTONUP: case WM_RBUTTONUP: case WM_MBUTTONUP: onMouse(h, w, 0); return 0;
    case WM_KILLFOCUS:
        memset(g_keys, 0, sizeof g_keys);
        g_mouseMask = 0;
        logFocus(0);
        return 0;
    case WM_SETFOCUS: logFocus(1); return 0;
    case WM_DESTROY: PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(h, m, w, l);
}

static PFN_XINPUT_GET_STATE loadXInput(const char **name) {
    static const wchar_t *dlls[] = {L"xinput1_3.dll", L"xinput1_4.dll", L"xinput9_1_0.dll"};
    static const char *names[] = {"xinput1_3.dll", "xinput1_4.dll", "xinput9_1_0.dll"};
    for (int i = 0; i < 3; i++) {
        HMODULE mod = LoadLibraryW(dlls[i]);
        if (!mod) continue;
        PFN_XINPUT_GET_STATE fn = (PFN_XINPUT_GET_STATE)(void *)GetProcAddress(mod, "XInputGetState");
        if (fn) { *name = names[i]; return fn; }
        FreeLibrary(mod);
    }
    *name = "none";
    return NULL;
}

typedef struct {
    IDXGISwapChain *sc;
    ID3D11Device *dev;
    ID3D11DeviceContext *ctx;
    ID3D11RenderTargetView *rtv;
} D3D;

static void releaseD3D(D3D *d) {
    if (d->rtv) ID3D11RenderTargetView_Release(d->rtv);
    if (d->ctx) ID3D11DeviceContext_Release(d->ctx);
    if (d->dev) ID3D11Device_Release(d->dev);
    if (d->sc) IDXGISwapChain_Release(d->sc);
    memset(d, 0, sizeof *d);
}

// Returns S_OK with d->rtv set, or the failure (d left empty -> GDI fallback).
static HRESULT initD3D(D3D *d, HWND hwnd, int sw, int sh) {
    memset(d, 0, sizeof *d);
    HMODULE mod = LoadLibraryW(L"d3d11.dll");
    if (!mod) return HRESULT_FROM_WIN32(GetLastError());
    PFN_D3D11_CREATE_DEVICE_AND_SWAP_CHAIN create = (PFN_D3D11_CREATE_DEVICE_AND_SWAP_CHAIN)(void *)
        GetProcAddress(mod, "D3D11CreateDeviceAndSwapChain");
    if (!create) return HRESULT_FROM_WIN32(GetLastError());
    DXGI_SWAP_CHAIN_DESC sd = {0};
    sd.BufferCount = 2; sd.BufferDesc.Width = sw; sd.BufferDesc.Height = sh;
    sd.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
    sd.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT; sd.OutputWindow = hwnd;
    sd.SampleDesc.Count = 1; sd.Windowed = TRUE; sd.SwapEffect = DXGI_SWAP_EFFECT_DISCARD;
    HRESULT hr = create(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0, D3D11_SDK_VERSION,
                        &sd, &d->sc, &d->dev, NULL, &d->ctx);
    if (FAILED(hr)) { releaseD3D(d); return hr; }
    ID3D11Texture2D *bb = NULL;
    hr = IDXGISwapChain_GetBuffer(d->sc, 0, &IID_ID3D11Texture2D, (void **)&bb);
    if (SUCCEEDED(hr)) {
        hr = ID3D11Device_CreateRenderTargetView(d->dev, (ID3D11Resource *)bb, NULL, &d->rtv);
        ID3D11Texture2D_Release(bb);
    }
    if (FAILED(hr)) releaseD3D(d);
    return hr;
}

int WINAPI wWinMain(HINSTANCE inst, HINSTANCE prev, PWSTR cmd, int show) {
    (void)prev; (void)cmd; (void)show;
    WNDCLASSW wc = {0};
    wc.lpfnWndProc = wndproc; wc.hInstance = inst; wc.lpszClassName = L"LatencyProbe";
    wc.hCursor = LoadCursor(NULL, IDC_ARROW);
    RegisterClassW(&wc);
    int sw = GetSystemMetrics(SM_CXSCREEN), sh = GetSystemMetrics(SM_CYSCREEN);
    HWND hwnd = CreateWindowExW(WS_EX_TOPMOST, wc.lpszClassName, L"Latency Probe", WS_POPUP | WS_VISIBLE,
                                0, 0, sw, sh, NULL, NULL, inst, NULL);
    SetForegroundWindow(hwnd);
    SetFocus(hwnd);

    D3D d3d;
    HRESULT d3dHr = initD3D(&d3d, hwnd, sw, sh);
    const char *xinputName;
    PFN_XINPUT_GET_STATE xinputGetState = loadXInput(&xinputName);
    LARGE_INTEGER qpf;
    QueryPerformanceFrequency(&qpf);

    // Focus messages before this point are not logged; the line after the header gives the state.
    openLog();
    char buf[256];
    snprintf(buf, sizeof buf, "# LatencyProbe 1 qpf=%lld render=%s xinput=%s size=%dx%d",
             (long long)qpf.QuadPart, d3d.rtv ? "d3d11" : "gdi", xinputName, sw, sh);
    logLine(buf);
    if (!d3d.rtv) logError("d3d11_init_failed", d3dHr);
    logFocus(GetFocus() == hwnd);

    int padSeen[XUSER_MAX_COUNT] = {0};
    int prevKey = 0, prevMouse = 0, prevLevel = 0;
    MSG msg;
    for (;;) {
        while (PeekMessageW(&msg, NULL, 0, 0, PM_REMOVE)) {
            if (msg.message == WM_QUIT) return 0;
            TranslateMessage(&msg); DispatchMessageW(&msg);
        }
        int pad = 0;
        for (DWORD i = 0; xinputGetState && i < XUSER_MAX_COUNT; i++) {
            XINPUT_STATE st;
            if (xinputGetState(i, &st) != ERROR_SUCCESS) continue;
            if (!padSeen[i]) {
                padSeen[i] = 1;
                snprintf(buf, sizeof buf, "P %lld %lu", qpc(), (unsigned long)i);
                logLine(buf);
            }
            if (st.Gamepad.wButtons) pad = 1;
        }
        int key = 0;
        for (int i = 0; i < 256 && !key; i++) key = g_keys[i];
        int mouse = g_mouseMask != 0;
        int level = key || mouse || pad;

        const char *source = NULL;
        long long qpcInput = 0;
        if (level != prevLevel) {
            qpcInput = qpc();
            source = key != prevKey ? "key" : mouse != prevMouse ? "mouse" : "pad";
        }
        prevKey = key; prevMouse = mouse; prevLevel = level;

        if (d3d.rtv) {
            float c = level ? 1.0f : 0.0f;
            float col[4] = {c, c, c, 1.0f};
            ID3D11DeviceContext_OMSetRenderTargets(d3d.ctx, 1, &d3d.rtv, NULL);
            ID3D11DeviceContext_ClearRenderTargetView(d3d.ctx, d3d.rtv, col);
            HRESULT hr = IDXGISwapChain_Present(d3d.sc, 0, 0);
            if (FAILED(hr)) {
                logError("present_failed", hr);
                releaseD3D(&d3d);  // the GDI fill below shows this level; E is stamped after it
            }
        }
        if (!d3d.rtv) {
            HDC dc = GetDC(hwnd);
            RECT r = {0, 0, sw, sh};
            FillRect(dc, &r, (HBRUSH)GetStockObject(level ? WHITE_BRUSH : BLACK_BRUSH));
            GdiFlush();
            ReleaseDC(hwnd, dc);
        }
        if (source) {
            snprintf(buf, sizeof buf, "E %lld %lld %s %d", qpcInput, qpc(), source, level);
            logLine(buf);
        }
        if (!d3d.rtv) Sleep(1);
    }
}
