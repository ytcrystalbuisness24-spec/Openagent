//go:build windows

package phoneenv

import "golang.org/x/sys/windows"

func diskSpaceMB(path string) (totalMB, availMB uint64, err error) {
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return 0, 0, err
	}
	var freeBytesAvail, totalBytes, totalFreeBytes uint64
	if err := windows.GetDiskFreeSpaceEx(p, &freeBytesAvail, &totalBytes, &totalFreeBytes); err != nil {
		return 0, 0, err
	}
	return totalBytes / (1024 * 1024), freeBytesAvail / (1024 * 1024), nil
}
