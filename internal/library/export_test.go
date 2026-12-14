package library

import (
	"os"
	"testing"
)

func SetTempChmodForTest(t *testing.T, chmod func(*os.File, os.FileMode) error) {
	original := chmodTemp
	t.Cleanup(func() { chmodTemp = original })
	chmodTemp = chmod
}
