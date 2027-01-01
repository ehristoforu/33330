package cryptoutil

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/subtle"
	"fmt"
	"hash"
	"slices"
)

// --- AES-CBC + HMAC ESP crypter (encrypt-then-MAC) ---

type espCBC struct {
	block    cipher.Block
	integ    *Integrity
	integKey []byte
	mac      hash.Hash // reused across calls (single-goroutine data path)

	// enc and dec are the CBC modes, built on first use and re-pointed at each
	// packet's IV. cipher.NewCBC* allocates the mode and a copy of the IV on
	// every call; crypto/tls keeps one per direction and calls SetIV for the
	// same reason. Nil when the block's mode does not offer SetIV, in which
	// case every packet builds its own, as before.
	enc, dec cbcMode

	// macBuf receives each ICV. A stack array here would escape through the
	// hash.Hash interface and cost an allocation per packet in each direction,
	// which is what it did.
	macBuf [64]byte
}

// cbcMode is a CBC BlockMode whose IV can be reset, which every mode
// crypto/cipher returns provides.
type cbcMode interface {
	cipher.BlockMode
	SetIV([]byte)
}

func (c *espCBC) encrypter(iv []byte) cipher.BlockMode {
	if c.enc != nil {
		c.enc.SetIV(iv)
		return c.enc
	}
	m := cipher.NewCBCEncrypter(c.block, iv)
	c.enc, _ = m.(cbcMode)
	return m
}

func (c *espCBC) decrypter(iv []byte) cipher.BlockMode {
	if c.dec != nil {
		c.dec.SetIV(iv)
		return c.dec
	}
	m := cipher.NewCBCDecrypter(c.block, iv)
	c.dec, _ = m.(cbcMode)
	return m
}

func (c *espCBC) Overhead() int { return aes.BlockSize + c.integ.ICVLen }
func (c *espCBC) BlockLen() int { return aes.BlockSize }

func (c *espCBC) Seal(dst, aad, plaintext []byte) ([]byte, error) {
	if len(plaintext)%aes.BlockSize != 0 {
		return nil, fmt.Errorf("cryptoutil: CBC plaintext not block-aligned (%d)", len(plaintext))
	}
	start := len(dst)
	// Reserve IV + ciphertext region, then fill. Grown in place when dst has
	// the room, which a caller-owned output buffer does.
	n := aes.BlockSize + len(plaintext)
	dst = slices.Grow(dst, n+c.integ.ICVLen)[:start+n]
	iv := dst[start : start+aes.BlockSize]
	if _, err := rand.Read(iv); err != nil {
		return nil, err
	}
	ct := dst[start+aes.BlockSize:]
	c.encrypter(iv).CryptBlocks(ct, plaintext)
	// MAC covers aad || iv || ciphertext; append the truncated ICV.
	c.mac.Reset()
	c.mac.Write(aad)
	c.mac.Write(dst[start:]) // iv || ct
	icv := c.mac.Sum(c.macBuf[:0])[:c.integ.ICVLen]
	dst = append(dst, icv...)
	return dst, nil
}

func (c *espCBC) Open(dst, aad, ivCtIcv []byte) ([]byte, error) {
	iv, ct, err := c.verify(aad, ivCtIcv)
	if err != nil {
		return nil, err
	}
	start := len(dst)
	dst = slices.Grow(dst, len(ct))[:start+len(ct)]
	c.decrypter(iv).CryptBlocks(dst[start:], ct)
	return dst, nil
}

// OpenInPlace verifies, then decrypts the ciphertext over itself -- an exact
// overlap, which CBC decryption permits. The IV is read by SetIV before the
// first block is overwritten, and it is not part of ct, so in-place decryption
// cannot clobber it.
func (c *espCBC) OpenInPlace(aad, ivCtIcv []byte) ([]byte, error) {
	iv, ct, err := c.verify(aad, ivCtIcv)
	if err != nil {
		return nil, err
	}
	c.decrypter(iv).CryptBlocks(ct, ct)
	return ct, nil
}

// verify checks the ICV over aad || iv || ciphertext before anything is
// decrypted, and splits out the IV and ciphertext.
func (c *espCBC) verify(aad, ivCtIcv []byte) (iv, ct []byte, err error) {
	if len(ivCtIcv) < aes.BlockSize+c.integ.ICVLen {
		return nil, nil, errCBCShort
	}
	icv := ivCtIcv[len(ivCtIcv)-c.integ.ICVLen:]
	rest := ivCtIcv[:len(ivCtIcv)-c.integ.ICVLen]
	c.mac.Reset()
	c.mac.Write(aad)
	c.mac.Write(rest)
	want := c.mac.Sum(c.macBuf[:0])[:c.integ.ICVLen]
	if subtle.ConstantTimeCompare(want, icv) != 1 {
		return nil, nil, errCBCIntegrity
	}
	iv, ct = rest[:aes.BlockSize], rest[aes.BlockSize:]
	if len(ct)%aes.BlockSize != 0 {
		return nil, nil, errCBCAlign
	}
	return iv, ct, nil
}
