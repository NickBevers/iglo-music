//go:build linux

package output

import (
	"os"
	"syscall"
)

func limitAPLayPipe(pipe *os.File) (int, error) {
	// Linux rounds up to a page. Keeping the pipe small bounds audio that
	// aplay has not yet read, separately from its ALSA buffer.
	const setPipeSize = 1031 // F_SETPIPE_SZ in linux/fcntl.h.
	size, _, err := syscall.Syscall(syscall.SYS_FCNTL, pipe.Fd(), setPipeSize, 4096)
	if err != 0 {
		return 0, err
	}
	return int(size), nil
}
