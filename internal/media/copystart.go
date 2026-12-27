package media

import (
	"bufio"
	"bytes"
	"context"
	"fmt"
	"os/exec"
	"strconv"
	"strings"
	"time"
)

// copyStartTimeout bounds the look-up of a copied session's real start; the first segment is waited for longer.
const copyStartTimeout = 15 * time.Second

// copyStart returns where in the file the HLS output of a video-copy session really begins. A copied
// stream can only begin at a keyframe, so ffmpeg starts it up to a whole GOP before the requested
// second. Players add the start to their own clock: with the requested second instead of the real
// one, every subtitle showed that much too early.
//
// It copies up to the first video packet with the same seek as the session, so it lands on the same
// packets; their timestamps are relative to the requested second. Audio that begins before the video
// (it can, in MPEG-TS files) comes out as well and is then what the stream begins with. Only the video
// is limited to one packet: a limit on the audio too would end the run before the video's packet.
func copyStart(ctx context.Context, sp HLSSpec) (float64, error) {
	ctx, cancel := context.WithTimeout(ctx, copyStartTimeout)
	defer cancel()
	args := []string{"-hide_banner", "-loglevel", "error", "-nostdin", "-ss", fmt.Sprintf("%.3f", sp.Start), "-i", sp.Item.Path,
		"-map", "0:v:0", "-c:v", "copy", "-frames:v", "1"}
	audioCopy := sp.Decision.AudioIdx >= 0 && sp.Decision.AudioCopy
	if audioCopy {
		args = append(args, "-map", fmt.Sprintf("0:a:%d", sp.Decision.AudioIdx), "-c:a", "copy")
	}
	args = append(args, "-f", "framecrc", "-")
	out, err := exec.CommandContext(ctx, FFmpeg, args...).Output()
	if err != nil {
		return 0, err
	}
	first, ok := firstPTS(out)
	if !ok {
		return 0, fmt.Errorf("no video packet after %.3f s", sp.Start)
	}
	if sp.Decision.AudioIdx >= 0 && !audioCopy {
		first = min(first, 0) // transcoded audio is cut exactly at the requested second
	}
	return max(0, sp.Start+first), nil
}

// firstPTS reads ffmpeg's framecrc output and returns the earliest timestamp of the streams' first
// packets, in seconds. ok is false without a video (stream 0) packet.
func firstPTS(out []byte) (first float64, ok bool) {
	tb := map[string]float64{}
	seen := map[string]bool{}
	sc := bufio.NewScanner(bytes.NewReader(out))
	sc.Buffer(nil, 1<<20)
	for sc.Scan() {
		line := sc.Text()
		if rest, found := strings.CutPrefix(line, "#tb "); found { // #tb 0: 1/1000
			idx, frac, _ := strings.Cut(rest, ": ")
			n, d, _ := strings.Cut(frac, "/")
			num, _ := strconv.ParseFloat(strings.TrimSpace(n), 64)
			den, _ := strconv.ParseFloat(strings.TrimSpace(d), 64)
			if den > 0 {
				tb[idx] = num / den
			}
			continue
		}
		f := strings.Split(line, ",") // stream, dts, pts, duration, size, crc
		if strings.HasPrefix(line, "#") || len(f) < 3 {
			continue
		}
		idx := strings.TrimSpace(f[0])
		pts, err := strconv.ParseFloat(strings.TrimSpace(f[2]), 64)
		if err != nil || seen[idx] || tb[idx] == 0 {
			continue
		}
		if t := pts * tb[idx]; len(seen) == 0 || t < first {
			first = t
		}
		seen[idx] = true
	}
	return first, seen["0"]
}
