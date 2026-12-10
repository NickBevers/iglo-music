//go:build !linux

package output

import "os"

func limitAPLayPipe(_ *os.File) (int, error) {
	// The player runs on Linux. Other systems support development with a
	// fake child; use a generous estimate for their default pipe capacity.
	return 65536, nil
}
