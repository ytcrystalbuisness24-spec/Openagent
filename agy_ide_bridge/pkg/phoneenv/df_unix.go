//go:build unix

package phoneenv

import "syscall"

func diskSpaceMB(path string) (totalMB, availMB uint64, err error) {
	var st syscall.Statfs_t
	if err := syscall.Statfs(path, &st); err != nil {
		return 0, 0, err
	}
	return (st.Blocks * uint64(st.Bsize)) / (1024 * 1024), (st.Bavail * uint64(st.Bsize)) / (1024 * 1024), nil
}
