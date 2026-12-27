package media

import (
	"context"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

func TestFirstPTS(t *testing.T) {
	out := "#software: Lavf\n#tb 0: 1/1000\n#tb 1: 1/48000\n0,      -7380,      -7300,       40,     752, 0x1\n1,    -350400,    -350400,     1024,     300, 0x2\n1,     0,     0,     1024,     300, 0x2\n"
	if got, ok := firstPTS([]byte(out)); !ok || got != -7.3 {
		t.Fatalf("got %v %v, want -7.3", got, ok)
	}
	if _, ok := firstPTS([]byte("#tb 1: 1/48000\n1, 0, 0, 1024, 300, 0x2\n")); ok {
		t.Fatal("a start without a video packet must not be trusted")
	}
}

// frameHash returns the hash of the first picture of in, after an exact (decoding) seek.
func frameHash(t *testing.T, in, at string) string {
	t.Helper()
	out, err := exec.Command(FFmpeg, "-v", "error", "-ss", at, "-i", in, "-map", "0:v:0", "-frames:v", "1", "-f", "framemd5", "-").Output()
	if err != nil {
		t.Fatalf("hash of %s at %s: %v", in, at, err)
	}
	lines := strings.Split(strings.TrimSpace(string(out)), "\n")
	f := strings.Split(lines[len(lines)-1], ",")
	return strings.TrimSpace(f[len(f)-1])
}

// A resumed remux begins at the keyframe before the requested second and Session.Start must say so:
// the players place the subtitles by it.
func TestCopiedSessionReportsItsRealStart(t *testing.T) {
	dir := t.TempDir()
	src := filepath.Join(dir, "gop.mkv")
	// a keyframe every 8 s, so that the one before 21.3 s is at 16 s
	if out, err := exec.Command(FFmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc=size=320x180:rate=25:duration=40",
		"-f", "lavfi", "-i", "sine=duration=40", "-c:v", "libx264", "-preset", "ultrafast", "-bf", "2", "-g", "200", "-keyint_min", "200",
		"-sc_threshold", "0", "-pix_fmt", "yuv420p", "-c:a", "aac", src).CombinedOutput(); err != nil {
		t.Skipf("cannot make the test clip: %v %s", err, out)
	}
	it := probeItem(t, src)
	enc := NewEncoders()
	m := NewManager(filepath.Join(dir, "cache"), enc, quiet)
	defer m.StopAll()
	for _, audioCopy := range []bool{true, false} {
		d := Decision{Mode: "remux", VideoCopy: true, AudioCopy: audioCopy}
		s, err := m.Start(context.Background(), HLSSpec{Item: it, UserID: 1, Decision: d, Start: 21.3})
		if err != nil {
			t.Fatal(err)
		}
		if s.Start < 15.9 || s.Start > 16.05 {
			t.Fatalf("audio copy %v: start %.3f, want the keyframe at 16", audioCopy, s.Start)
		}
		if got, want := frameHash(t, filepath.Join(s.Dir, "seg00000.ts"), "0"), frameHash(t, src, "16"); got != want {
			t.Fatalf("audio copy %v: the first picture is not the one at %.3f s", audioCopy, s.Start)
		}
	}
	// nothing to look up at the beginning of the file
	s, err := m.Start(context.Background(), HLSSpec{Item: it, UserID: 1, Decision: Decision{Mode: "remux", VideoCopy: true, AudioCopy: true}})
	if err != nil || s.Start != 0 {
		t.Fatalf("start %v %v, want 0", s, err)
	}
}
