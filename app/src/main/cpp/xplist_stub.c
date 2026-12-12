/* XML plist is unused by this Android receiver; binary plist support is in libplist. */
#include <stdint.h>
#include <stddef.h>
typedef void* plist_t;
void plist_xml_init(void){} void plist_xml_deinit(void){} void plist_xml_set_debug(int d){(void)d;}
void plist_to_xml(plist_t p,char **o,uint32_t *n){(void)p;if(o)*o=NULL;if(n)*n=0;}
void plist_from_xml(const char*x,uint32_t n,plist_t*p){(void)x;(void)n;if(p)*p=NULL;}
