//go:build !unix && !windows

package phoneenv

import "errors"

func diskSpaceMB(path string) (totalMB, availMB uint64, err error) {
	return 0, 0, errors.New("df unsupported on this platform")
}
